package com.bank.simulator;

import com.bank.simulator.service.RateLimiterService;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = RateLimiterService.class)
@ImportAutoConfiguration(RedisAutoConfiguration.class)
class RedisRateLimiterIntegrationTest {

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Autowired
    private RateLimiterService rateLimiterService;

    private boolean isRedisAvailable() {
        RedisConnectionFactory connectionFactory = stringRedisTemplate.getConnectionFactory();
        if (connectionFactory == null) {
            return false;
        }
        try (RedisConnection connection = connectionFactory.getConnection()) {
            connection.ping();
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private void requireOrSkipRedis() {
        if (isRedisAvailable()) {
            return;
        }
        if ("true".equalsIgnoreCase(System.getenv("REQUIRE_REDIS"))) {
            fail("Redis is required (REQUIRE_REDIS=true) but is not reachable");
        }
        Assumptions.assumeTrue(false, "Skipping live Redis test because Redis is not running");
    }

    @Test
    @DisplayName("Redis connection failure to unreachable server fails closed without bypassing rate limit")
    void unreachableRedisFailsClosed() {
        RedisStandaloneConfiguration config = new RedisStandaloneConfiguration("127.0.0.1", 6399);
        LettuceClientConfiguration clientConfig = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofMillis(300))
                .clientOptions(ClientOptions.builder()
                        .timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(300)))
                        .build())
                .build();

        LettuceConnectionFactory unreachableFactory = new LettuceConnectionFactory(config, clientConfig);
        unreachableFactory.afterPropertiesSet();
        try {
            StringRedisTemplate unreachableTemplate = new StringRedisTemplate(unreachableFactory);
            unreachableTemplate.afterPropertiesSet();
            RateLimiterService isolatedService = new RateLimiterService(unreachableTemplate);

            assertFalse(isolatedService.allowLoginRequest("192.168.1.99"));
            assertFalse(isolatedService.allowTransferRequest("client-user-99"));
        } finally {
            unreachableFactory.destroy();
        }
    }

    @Test
    @DisplayName("Live Redis: verifies key creation, 60s TTL, 10-request limit, shared instances, and concurrency")
    void liveRedisDistributedRateLimitVerification() throws Exception {
        requireOrSkipRedis();

        String clientKey = "it-" + UUID.randomUUID();
        String redisKey = "login:" + clientKey;
        String otherKey = "it-other-" + UUID.randomUUID();
        String otherRedisKey = "login:" + otherKey;

        try {
            // 1. First request creates key with count 1 and ~60s TTL
            assertTrue(rateLimiterService.allowLoginRequest(clientKey));
            assertEquals("1", stringRedisTemplate.opsForValue().get(redisKey));
            Long initialTtl = stringRedisTemplate.getExpire(redisKey, TimeUnit.SECONDS);
            assertNotNull(initialTtl);
            assertTrue(initialTtl > 0 && initialTtl <= 60, "Expected TTL in (0, 60], got " + initialTtl);

            // 2. Requests 2..10 allowed across two service instances sharing the same Redis server
            RateLimiterService secondInstance = new RateLimiterService(stringRedisTemplate);
            for (int i = 2; i <= 10; i++) {
                RateLimiterService target = (i % 2 == 0) ? secondInstance : rateLimiterService;
                assertTrue(target.allowLoginRequest(clientKey), "Request " + i + " should be allowed");
            }

            // 3 & 4. Request 11+ rejected
            assertFalse(rateLimiterService.allowLoginRequest(clientKey));
            assertFalse(secondInstance.allowLoginRequest(clientKey));

            // 6. Independent client key has its own counter
            assertTrue(rateLimiterService.allowLoginRequest(otherKey));
            assertEquals("1", stringRedisTemplate.opsForValue().get(otherRedisKey));

            // 8. Simultaneous requests against a fresh key never exceed 10
            String concurrentKey = "it-conc-" + UUID.randomUUID();
            String concurrentRedisKey = "login:" + concurrentKey;
            try {
                int threads = 25;
                ExecutorService pool = Executors.newFixedThreadPool(threads);
                CountDownLatch ready = new CountDownLatch(threads);
                CountDownLatch start = new CountDownLatch(1);
                AtomicInteger allowed = new AtomicInteger(0);
                AtomicInteger rejected = new AtomicInteger(0);

                List<Callable<Void>> tasks = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    RateLimiterService target = (i % 2 == 0) ? rateLimiterService : secondInstance;
                    tasks.add(() -> {
                        ready.countDown();
                        start.await();
                        if (target.allowLoginRequest(concurrentKey)) {
                            allowed.incrementAndGet();
                        } else {
                            rejected.incrementAndGet();
                        }
                        return null;
                    });
                }

                List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
                ready.await();
                start.countDown();
                for (Future<Void> f : futures) {
                    f.get();
                }
                pool.shutdownNow();

                assertEquals(10, allowed.get());
                assertEquals(15, rejected.get());
            } finally {
                stringRedisTemplate.delete(concurrentRedisKey);
            }
        } finally {
            stringRedisTemplate.delete(List.of(redisKey, otherRedisKey));
        }
    }

    @Test
    @DisplayName("Live Redis: verifies transfer key creation, 60s TTL, 20-request limit, independence from login, and concurrency")
    void liveRedisTransferDistributedRateLimitVerification() throws Exception {
        requireOrSkipRedis();

        String clientKey = "it-tx-" + UUID.randomUUID();
        String transferRedisKey = "transfer:" + clientKey;
        String loginRedisKey = "login:" + clientKey;

        try {
            // First transfer request creates transfer:<key> with count 1 and ~60s TTL
            assertTrue(rateLimiterService.allowTransferRequest(clientKey));
            assertEquals("1", stringRedisTemplate.opsForValue().get(transferRedisKey));
            Long initialTtl = stringRedisTemplate.getExpire(transferRedisKey, TimeUnit.SECONDS);
            assertNotNull(initialTtl);
            assertTrue(initialTtl > 0 && initialTtl <= 60, "Expected TTL in (0, 60], got " + initialTtl);

            // Requests 2..20 allowed across two instances
            RateLimiterService secondInstance = new RateLimiterService(stringRedisTemplate);
            for (int i = 2; i <= 20; i++) {
                RateLimiterService target = (i % 2 == 0) ? secondInstance : rateLimiterService;
                assertTrue(target.allowTransferRequest(clientKey), "Transfer " + i + " should be allowed");
            }

            // 21+ rejected, while login:<key> remains independent
            assertFalse(rateLimiterService.allowTransferRequest(clientKey));
            assertFalse(secondInstance.allowTransferRequest(clientKey));
            assertTrue(rateLimiterService.allowLoginRequest(clientKey));

            // Simultaneous transfer requests against a fresh key never exceed 20
            String concurrentKey = "it-tx-conc-" + UUID.randomUUID();
            String concurrentRedisKey = "transfer:" + concurrentKey;
            try {
                int threads = 30;
                ExecutorService pool = Executors.newFixedThreadPool(threads);
                CountDownLatch ready = new CountDownLatch(threads);
                CountDownLatch start = new CountDownLatch(1);
                AtomicInteger allowed = new AtomicInteger(0);
                AtomicInteger rejected = new AtomicInteger(0);

                List<Callable<Void>> tasks = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    RateLimiterService target = (i % 2 == 0) ? rateLimiterService : secondInstance;
                    tasks.add(() -> {
                        ready.countDown();
                        start.await();
                        if (target.allowTransferRequest(concurrentKey)) {
                            allowed.incrementAndGet();
                        } else {
                            rejected.incrementAndGet();
                        }
                        return null;
                    });
                }

                List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
                ready.await();
                start.countDown();
                for (Future<Void> f : futures) {
                    f.get();
                }
                pool.shutdownNow();

                assertEquals(20, allowed.get());
                assertEquals(10, rejected.get());
            } finally {
                stringRedisTemplate.delete(concurrentRedisKey);
            }
        } finally {
            stringRedisTemplate.delete(List.of(transferRedisKey, loginRedisKey));
        }
    }
}

