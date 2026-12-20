package com.bank.simulator;

import com.bank.simulator.security.RateLimitFilter;
import com.bank.simulator.service.AuditLogService;
import com.bank.simulator.service.RateLimiterService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class RateLimiterServiceTest {

    /**
     * Thread-safe in-memory simulation of Redis Lua execution (`INCR` + `EXPIRE` on count == 1)
     * with a controllable clock to verify window expiration without sleeping 60 seconds.
     */
    private static class SimulatedRedisStore {
        private static class Entry {
            long count;
            long expiresAtEpochSeconds;
        }

        private final Map<String, Entry> store = new HashMap<>();
        private final AtomicLong currentEpochSeconds = new AtomicLong(1_000_000L);

        synchronized long incrWithWindowExpiry(String key, long ttlSeconds) {
            long now = currentEpochSeconds.get();
            Entry existing = store.get(key);
            if (existing != null && now >= existing.expiresAtEpochSeconds) {
                store.remove(key);
                existing = null;
            }

            if (existing == null) {
                Entry created = new Entry();
                created.count = 1L;
                created.expiresAtEpochSeconds = now + ttlSeconds;
                store.put(key, created);
                return 1L;
            }

            existing.count += 1L;
            return existing.count;
        }

        synchronized Long getCount(String key) {
            long now = currentEpochSeconds.get();
            Entry existing = store.get(key);
            if (existing == null || now >= existing.expiresAtEpochSeconds) {
                return null;
            }
            return existing.count;
        }

        synchronized Long getTtlSeconds(String key) {
            long now = currentEpochSeconds.get();
            Entry existing = store.get(key);
            if (existing == null || now >= existing.expiresAtEpochSeconds) {
                return -2L;
            }
            return existing.expiresAtEpochSeconds - now;
        }

        void advanceSeconds(long seconds) {
            currentEpochSeconds.addAndGet(seconds);
        }

        synchronized Set<String> keys(String prefix) {
            return store.keySet().stream()
                    .filter(k -> k.startsWith(prefix))
                    .collect(java.util.stream.Collectors.toSet());
        }

        synchronized void delete(java.util.Collection<String> keys) {
            keys.forEach(store::remove);
        }
    }

    private SimulatedRedisStore simulatedStore;
    private StringRedisTemplate redisTemplate;
    private RateLimiterService rateLimiterService;

    @SuppressWarnings("unchecked")
    private StringRedisTemplate createMockTemplate(SimulatedRedisStore backingStore) {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        when(template.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenAnswer(invocation -> {
                    List<String> keys = invocation.getArgument(1);
                    String ttlArg = invocation.getArgument(2).toString();
                    return backingStore.incrWithWindowExpiry(keys.get(0), Long.parseLong(ttlArg));
                });
        when(template.scan(any(ScanOptions.class))).thenAnswer(invocation -> {
            ScanOptions options = invocation.getArgument(0);
            String pattern = options.getPattern();
            String prefix = pattern.endsWith("*") ? pattern.substring(0, pattern.length() - 1) : pattern;
            java.util.Iterator<String> iterator = backingStore.keys(prefix).iterator();
            return new Cursor<String>() {
                @Override public long getCursorId() { return 0; }
                @Override public Cursor.CursorId getId() { return Cursor.CursorId.initial(); }
                @Override public boolean isClosed() { return false; }
                @Override public long getPosition() { return 0; }
                @Override public void close() {}
                @Override public boolean hasNext() { return iterator.hasNext(); }
                @Override public String next() { return iterator.next(); }
            };
        });
        when(template.delete(any(java.util.Collection.class))).thenAnswer(invocation -> {
            java.util.Collection<String> keys = invocation.getArgument(0);
            backingStore.delete(keys);
            return (long) keys.size();
        });
        return template;
    }

    @BeforeEach
    void setUp() {
        simulatedStore = new SimulatedRedisStore();
        redisTemplate = createMockTemplate(simulatedStore);
        rateLimiterService = new RateLimiterService(redisTemplate);
    }

    @Test
    @DisplayName("1. First login request creates Redis counter=1 with 60s expiration using atomic Lua script")
    @SuppressWarnings("unchecked")
    void firstRequestCreatesCounterWithSixtySecondExpiration() {
        assertTrue(rateLimiterService.allowLoginRequest("10.0.0.1"));

        assertEquals(1L, simulatedStore.getCount("login:10.0.0.1"));
        assertEquals(60L, simulatedStore.getTtlSeconds("login:10.0.0.1"));

        ArgumentCaptor<RedisScript<Long>> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object> argCaptor = ArgumentCaptor.forClass(Object.class);

        verify(redisTemplate).execute(scriptCaptor.capture(), keysCaptor.capture(), argCaptor.capture());

        RedisScript<Long> capturedScript = scriptCaptor.getValue();
        assertInstanceOf(DefaultRedisScript.class, capturedScript);
        assertEquals(Long.class, capturedScript.getResultType());
        assertTrue(capturedScript.getScriptAsString().contains("INCR"));
        assertTrue(capturedScript.getScriptAsString().contains("if count == 1"));
        assertTrue(capturedScript.getScriptAsString().contains("EXPIRE"));
        assertEquals(List.of("login:10.0.0.1"), keysCaptor.getValue());
        assertEquals("60", argCaptor.getValue());
    }

    @Test
    @DisplayName("2-4. Requests 1-10 allowed, request 11+ rejected, and TTL is not reset")
    void requestsUpToTenAllowedThenRejectedWithoutResettingExpiration() {
        String clientIp = "192.168.10.25";

        for (int i = 1; i <= 10; i++) {
            assertTrue(rateLimiterService.allowLoginRequest(clientIp), "Request " + i + " should be allowed");
            simulatedStore.advanceSeconds(2);
        }

        // 11th and subsequent requests in the same window are rejected
        assertFalse(rateLimiterService.allowLoginRequest(clientIp));
        assertFalse(rateLimiterService.allowLoginRequest(clientIp));
        assertFalse(rateLimiterService.allowLoginRequest(clientIp));

        // Expiration remained anchored to the first request (60 - 20 = 40s remaining)
        assertEquals(40L, simulatedStore.getTtlSeconds("login:" + clientIp));
    }

    @Test
    @DisplayName("5. After 60s window expiration, a new request starts a fresh counter")
    void afterWindowExpirationNewRequestStartsFreshCounter() {
        String clientIp = "172.16.0.5";

        for (int i = 0; i < 10; i++) {
            assertTrue(rateLimiterService.allowLoginRequest(clientIp));
        }
        assertFalse(rateLimiterService.allowLoginRequest(clientIp));

        // Advance past the 60s TTL
        simulatedStore.advanceSeconds(60);

        assertTrue(rateLimiterService.allowLoginRequest(clientIp));
        assertEquals(1L, simulatedStore.getCount("login:" + clientIp));
        assertEquals(60L, simulatedStore.getTtlSeconds("login:" + clientIp));
    }

    @Test
    @DisplayName("6. Two different client keys maintain independent counters")
    void differentClientKeysHaveIndependentCounters() {
        for (int i = 0; i < 10; i++) {
            assertTrue(rateLimiterService.allowLoginRequest("client-A"));
        }
        assertFalse(rateLimiterService.allowLoginRequest("client-A"));

        assertTrue(rateLimiterService.allowLoginRequest("client-B"));
        assertEquals(1L, simulatedStore.getCount("login:client-B"));
    }

    @Test
    @DisplayName("7. Separate Spring Boot service instances share the same Redis counter")
    void multipleServiceInstancesShareSameCounter() {
        RateLimiterService instance1 = new RateLimiterService(createMockTemplate(simulatedStore));
        RateLimiterService instance2 = new RateLimiterService(createMockTemplate(simulatedStore));
        String sharedClient = "shared-ip-1";

        for (int i = 0; i < 5; i++) {
            assertTrue(instance1.allowLoginRequest(sharedClient));
            assertTrue(instance2.allowLoginRequest(sharedClient));
        }

        // 11th request on either instance is rejected
        assertFalse(instance1.allowLoginRequest(sharedClient));
        assertFalse(instance2.allowLoginRequest(sharedClient));
    }

    @Test
    @DisplayName("8. Simultaneous login requests across instances cannot exceed 10 allowed")
    void simultaneousRequestsAcrossInstancesCannotExceedLimit() throws Exception {
        RateLimiterService instance1 = new RateLimiterService(createMockTemplate(simulatedStore));
        RateLimiterService instance2 = new RateLimiterService(createMockTemplate(simulatedStore));

        int totalThreads = 30;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowedCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        try {
            List<Callable<Void>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < totalThreads; i++) {
                RateLimiterService target = (i % 2 == 0) ? instance1 : instance2;
                tasks.add(() -> {
                    ready.countDown();
                    start.await();
                    if (target.allowLoginRequest("concurrent-client")) {
                        allowedCount.incrementAndGet();
                    } else {
                        rejectedCount.incrementAndGet();
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
            ready.await();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get();
            }

            assertEquals(10, allowedCount.get());
            assertEquals(20, rejectedCount.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("9. Redis connection failures and null results fail closed (never bypass rate limit)")
    @SuppressWarnings("unchecked")
    void redisFailureFailsClosed() throws Exception {
        StringRedisTemplate failingTemplate = mock(StringRedisTemplate.class);
        when(failingTemplate.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));

        RateLimiterService failingService = new RateLimiterService(failingTemplate);
        assertFalse(failingService.allowLoginRequest("10.1.2.3"));

        // Timeout also fails closed
        when(failingTemplate.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenThrow(new QueryTimeoutException("Redis command timed out"));
        assertFalse(failingService.allowLoginRequest("10.1.2.3"));

        // Null script result also fails closed
        when(failingTemplate.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenReturn(null);
        assertFalse(failingService.allowLoginRequest("10.1.2.3"));

        // Verify RateLimitFilter rejects the request cleanly with 429 and does not invoke filterChain
        AuditLogService auditLogService = mock(AuditLogService.class);
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        RateLimitFilter filter = new RateLimitFilter(failingService, auditLogService, objectMapper);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/auth/login");
        request.setRemoteAddr("10.1.2.3");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = mock(MockFilterChain.class);

        filter.doFilter(request, response, filterChain);

        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("Too many login attempts. Please try again later."));
        verifyNoInteractions(filterChain);
    }

    @Test
    @DisplayName("Null and blank client keys map safely to login:anonymous and transfer:anonymous")
    void nullAndBlankClientKeysHandledSafely() {
        assertTrue(rateLimiterService.allowLoginRequest(null));
        assertTrue(rateLimiterService.allowLoginRequest(""));
        assertTrue(rateLimiterService.allowLoginRequest("   "));

        assertTrue(rateLimiterService.allowTransferRequest(null));
        assertTrue(rateLimiterService.allowTransferRequest(""));
        assertTrue(rateLimiterService.allowTransferRequest("   "));

        assertEquals(3L, simulatedStore.getCount("login:anonymous"));
        assertEquals(3L, simulatedStore.getCount("transfer:anonymous"));
    }

    @Test
    @DisplayName("Transfer 1: First transfer request creates Redis counter=1 with 60s expiration")
    @SuppressWarnings("unchecked")
    void firstTransferRequestCreatesCounterWithSixtySecondExpiration() {
        assertTrue(rateLimiterService.allowTransferRequest("alice"));

        assertEquals(1L, simulatedStore.getCount("transfer:alice"));
        assertEquals(60L, simulatedStore.getTtlSeconds("transfer:alice"));

        ArgumentCaptor<RedisScript<Long>> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        ArgumentCaptor<List<String>> keysCaptor = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Object> argCaptor = ArgumentCaptor.forClass(Object.class);

        verify(redisTemplate).execute(scriptCaptor.capture(), keysCaptor.capture(), argCaptor.capture());
        assertEquals(Long.class, scriptCaptor.getValue().getResultType());
        assertEquals(List.of("transfer:alice"), keysCaptor.getValue());
        assertEquals("60", argCaptor.getValue());
    }

    @Test
    @DisplayName("Transfer 2-4: Requests 1-20 allowed, 21+ rejected without resetting TTL")
    void transferRequestsUpToTwentyAllowedThenRejected() {
        String user = "bob";

        for (int i = 1; i <= 20; i++) {
            assertTrue(rateLimiterService.allowTransferRequest(user), "Transfer " + i + " should be allowed");
            simulatedStore.advanceSeconds(1);
        }

        assertFalse(rateLimiterService.allowTransferRequest(user));
        assertFalse(rateLimiterService.allowTransferRequest(user));
        assertFalse(rateLimiterService.allowTransferRequest(user));

        assertEquals(40L, simulatedStore.getTtlSeconds("transfer:" + user));
    }

    @Test
    @DisplayName("Transfer 5: After 60s window expiration, transfer counter starts fresh")
    void afterTransferWindowExpirationCounterStartsFresh() {
        String user = "charlie";

        for (int i = 0; i < 20; i++) {
            assertTrue(rateLimiterService.allowTransferRequest(user));
        }
        assertFalse(rateLimiterService.allowTransferRequest(user));

        simulatedStore.advanceSeconds(60);

        assertTrue(rateLimiterService.allowTransferRequest(user));
        assertEquals(1L, simulatedStore.getCount("transfer:" + user));
        assertEquals(60L, simulatedStore.getTtlSeconds("transfer:" + user));
    }

    @Test
    @DisplayName("Transfer 6-7: Client keys and login/transfer namespaces remain completely independent")
    void transferKeysAndLoginNamespacesAreIndependent() {
        for (int i = 0; i < 10; i++) {
            assertTrue(rateLimiterService.allowLoginRequest("user1"));
        }
        assertFalse(rateLimiterService.allowLoginRequest("user1"));

        // Transfer limit for the same clientKey is unaffected
        for (int i = 0; i < 20; i++) {
            assertTrue(rateLimiterService.allowTransferRequest("user1"));
        }
        assertFalse(rateLimiterService.allowTransferRequest("user1"));

        // Different transfer client key has its own counter
        assertTrue(rateLimiterService.allowTransferRequest("user2"));
        assertEquals(1L, simulatedStore.getCount("transfer:user2"));
        assertNull(simulatedStore.getCount("login:user2"));
    }

    @Test
    @DisplayName("Transfer 8: Separate Spring Boot instances share the same transfer counter")
    void multipleInstancesShareTransferCounter() {
        RateLimiterService instance1 = new RateLimiterService(createMockTemplate(simulatedStore));
        RateLimiterService instance2 = new RateLimiterService(createMockTemplate(simulatedStore));
        String user = "shared-transfer-user";

        for (int i = 0; i < 10; i++) {
            assertTrue(instance1.allowTransferRequest(user));
            assertTrue(instance2.allowTransferRequest(user));
        }

        assertFalse(instance1.allowTransferRequest(user));
        assertFalse(instance2.allowTransferRequest(user));
    }

    @Test
    @DisplayName("Transfer 9: Simultaneous transfer requests across instances cannot exceed 20")
    void simultaneousTransferRequestsCannotExceedLimit() throws Exception {
        RateLimiterService instance1 = new RateLimiterService(createMockTemplate(simulatedStore));
        RateLimiterService instance2 = new RateLimiterService(createMockTemplate(simulatedStore));

        int totalThreads = 35;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger allowedCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        try {
            List<Callable<Void>> tasks = new java.util.ArrayList<>();
            for (int i = 0; i < totalThreads; i++) {
                RateLimiterService target = (i % 2 == 0) ? instance1 : instance2;
                tasks.add(() -> {
                    ready.countDown();
                    start.await();
                    if (target.allowTransferRequest("concurrent-transfer-user")) {
                        allowedCount.incrementAndGet();
                    } else {
                        rejectedCount.incrementAndGet();
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = tasks.stream().map(pool::submit).toList();
            ready.await();
            start.countDown();
            for (Future<Void> future : futures) {
                future.get();
            }

            assertEquals(20, allowedCount.get());
            assertEquals(15, rejectedCount.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Transfer 10: Redis failure fails closed for transfer requests and RateLimitFilter rejects with 429")
    @SuppressWarnings("unchecked")
    void transferRedisFailureFailsClosed() throws Exception {
        StringRedisTemplate failingTemplate = mock(StringRedisTemplate.class);
        when(failingTemplate.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis"));

        RateLimiterService failingService = new RateLimiterService(failingTemplate);
        assertFalse(failingService.allowTransferRequest("alice"));

        when(failingTemplate.execute(any(RedisScript.class), anyList(), ArgumentMatchers.<Object>any()))
                .thenReturn(null);
        assertFalse(failingService.allowTransferRequest("alice"));

        AuditLogService auditLogService = mock(AuditLogService.class);
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        RateLimitFilter filter = new RateLimitFilter(failingService, auditLogService, objectMapper);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/client/transfers");
        request.setRemoteAddr("10.1.2.3");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = mock(MockFilterChain.class);

        filter.doFilter(request, response, filterChain);

        assertEquals(429, response.getStatus());
        assertTrue(response.getContentAsString().contains("Too many transfer requests. Please try again later."));
        verifyNoInteractions(filterChain);
    }

    @Test
    @DisplayName("Transfer 11: reset() clears both login: and transfer: keys without deleting unrelated Redis keys")
    void resetClearsLoginAndTransferKeysOnly() {
        rateLimiterService.allowLoginRequest("10.0.0.1");
        rateLimiterService.allowTransferRequest("alice");
        simulatedStore.incrWithWindowExpiry("session:keep-me", 300);

        assertEquals(1L, simulatedStore.getCount("login:10.0.0.1"));
        assertEquals(1L, simulatedStore.getCount("transfer:alice"));
        assertEquals(1L, simulatedStore.getCount("session:keep-me"));

        rateLimiterService.reset();

        assertNull(simulatedStore.getCount("login:10.0.0.1"));
        assertNull(simulatedStore.getCount("transfer:alice"));
        assertEquals(1L, simulatedStore.getCount("session:keep-me"));
    }
}

