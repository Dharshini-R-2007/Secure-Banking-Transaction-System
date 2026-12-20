package com.bank.simulator.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Redis-backed fixed-window rate limiter using an atomic Lua script.
 *
 * <p>Because counters reset on fixed 60-second windows, clients can send up to roughly 2x the
 * configured limit across a window boundary (accepted trade-off for simplicity and atomicity).
 */
@Service
public class RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

    private final StringRedisTemplate redisTemplate;

    private static final int MAX_LOGIN_REQUESTS_PER_MINUTE = 10;
    private static final int MAX_TRANSFER_REQUESTS_PER_MINUTE = 20;
    private static final long WINDOW_DURATION_SECONDS = 60L;
    private static final String LOGIN_KEY_PREFIX = "login:";
    private static final String TRANSFER_KEY_PREFIX = "transfer:";

    private static final String RATE_LIMIT_LUA = """
            local count = redis.call('INCR', KEYS[1])

            if count == 1 or redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end

            return count
            """;

    private static final DefaultRedisScript<Long> RATE_LIMIT_SCRIPT;

    static {
        RATE_LIMIT_SCRIPT = new DefaultRedisScript<>();
        RATE_LIMIT_SCRIPT.setScriptText(RATE_LIMIT_LUA);
        RATE_LIMIT_SCRIPT.setResultType(Long.class);
    }

    public RateLimiterService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public boolean allowLoginRequest(String clientKey) {
        return evaluateRateLimit(LOGIN_KEY_PREFIX, clientKey, MAX_LOGIN_REQUESTS_PER_MINUTE, "Login");
    }

    public boolean allowTransferRequest(String clientKey) {
        return evaluateRateLimit(TRANSFER_KEY_PREFIX, clientKey, MAX_TRANSFER_REQUESTS_PER_MINUTE, "Transfer");
    }

    private boolean evaluateRateLimit(String keyPrefix, String clientKey, int maxRequests, String operationLabel) {
        String safeKey = (clientKey != null && !clientKey.isBlank()) ? clientKey.trim() : "anonymous";
        String redisKey = keyPrefix + safeKey;

        try {
            Long count = redisTemplate.execute(
                    RATE_LIMIT_SCRIPT,
                    List.of(redisKey),
                    String.valueOf(WINDOW_DURATION_SECONDS)
            );

            if (count == null) {
                log.error("{} rate limiter script returned null for key '{}'; rejecting request (fail-closed)",
                        operationLabel, redisKey);
                return false;
            }

            return count <= maxRequests;
        } catch (DataAccessException ex) {
            log.error("Redis unavailable while evaluating {} rate limit for key '{}'; rejecting request (fail-closed)",
                    operationLabel.toLowerCase(), redisKey, ex);
            return false;
        } catch (RuntimeException ex) {
            log.error("Unexpected error while evaluating {} rate limit for key '{}'; rejecting request (fail-closed)",
                    operationLabel.toLowerCase(), redisKey, ex);
            return false;
        }
    }

    public void reset() {
        deleteKeysByPrefix(LOGIN_KEY_PREFIX);
        deleteKeysByPrefix(TRANSFER_KEY_PREFIX);
    }

    private void deleteKeysByPrefix(String keyPrefix) {
        ScanOptions options = ScanOptions.scanOptions()
                .match(keyPrefix + "*")
                .count(100)
                .build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            List<String> batch = new ArrayList<>();
            while (cursor.hasNext()) {
                batch.add(cursor.next());
                if (batch.size() >= 100) {
                    redisTemplate.delete(batch);
                    batch.clear();
                }
            }
            if (!batch.isEmpty()) {
                redisTemplate.delete(batch);
            }
        } catch (DataAccessException ex) {
            log.warn("Unable to clear Redis rate-limit keys for prefix '{}' during reset", keyPrefix, ex);
        }
    }
}
