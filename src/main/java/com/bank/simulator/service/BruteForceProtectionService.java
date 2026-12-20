package com.bank.simulator.service;

import com.bank.simulator.entity.AuditAction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class BruteForceProtectionService {

    private static final Logger log = LoggerFactory.getLogger(BruteForceProtectionService.class);

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final long LOCK_TIME_DURATION_MINUTES = 15;
    private static final long LOCK_TIME_DURATION_SECONDS = LOCK_TIME_DURATION_MINUTES * 60;

    private static final String FAILED_ATTEMPT_LUA = """
            local count = redis.call('INCR', KEYS[1])
            if count == 1 or redis.call('TTL', KEYS[1]) == -1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            if count >= tonumber(ARGV[2]) then
                redis.call('SET', KEYS[2], '1', 'EX', ARGV[1])
            end
            return count
            """;

    private static final DefaultRedisScript<Long> FAILED_ATTEMPT_SCRIPT;

    static {
        FAILED_ATTEMPT_SCRIPT = new DefaultRedisScript<>();
        FAILED_ATTEMPT_SCRIPT.setScriptText(FAILED_ATTEMPT_LUA);
        FAILED_ATTEMPT_SCRIPT.setResultType(Long.class);
    }

    private final StringRedisTemplate redisTemplate;
    private final AuditLogService auditLogService;

    public BruteForceProtectionService(StringRedisTemplate redisTemplate, AuditLogService auditLogService) {
        this.redisTemplate = redisTemplate;
        this.auditLogService = auditLogService;
    }

    public boolean isLocked(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String user = username.trim().toLowerCase(Locale.ROOT);
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(buildKey(user, "lock")));
        } catch (RuntimeException ex) {
            log.error("Redis unavailable while checking lock status for user '{}'; failing closed", user, ex);
            return true;
        }
    }

    public void registerFailedAttempt(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        String user = username.trim().toLowerCase(Locale.ROOT);
        try {
            Long count = redisTemplate.execute(
                    FAILED_ATTEMPT_SCRIPT,
                    List.of(buildKey(user, "attempts"), buildKey(user, "lock")),
                    String.valueOf(LOCK_TIME_DURATION_SECONDS),
                    String.valueOf(MAX_FAILED_ATTEMPTS)
            );
            if (count != null && count >= MAX_FAILED_ATTEMPTS) {
                auditLogService.logEvent(
                        username,
                        AuditAction.BRUTE_FORCE_LOCKED,
                        "USER",
                        username,
                        "User locked out due to " + count + " consecutive failed login attempts",
                        "BLOCKED"
                );
            }
        } catch (RuntimeException ex) {
            log.error("Failed to register failed login attempt for user '{}'", user, ex);
        }
    }

    public void resetFailedAttempts(String username) {
        if (username == null || username.isBlank()) {
            return;
        }
        String user = username.trim().toLowerCase(Locale.ROOT);
        try {
            redisTemplate.delete(List.of(buildKey(user, "attempts"), buildKey(user, "lock")));
        } catch (DataAccessException ex) {
            log.warn("Unable to clear brute-force keys for user '{}'", user, ex);
        }
    }

    private String buildKey(String normalizedUser, String suffix) {
        return "bruteforce:{" + normalizedUser + "}:" + suffix;
    }
}
