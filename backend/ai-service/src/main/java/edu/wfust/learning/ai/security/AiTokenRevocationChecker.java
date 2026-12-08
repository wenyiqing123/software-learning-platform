package edu.wfust.learning.ai.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 校验 JWT 是否已被登出、修改密码或管理员禁用撤销。
 * 与 learning-service 共享 slp:auth:* Redis Key，并在 Redis 故障时默认 Fail-Closed。
 */
@Component
public class AiTokenRevocationChecker {
    private static final Logger log = LoggerFactory.getLogger(AiTokenRevocationChecker.class);

    private final StringRedisTemplate redis;
    private final boolean failClosedOnRedisError;

    @Autowired
    public AiTokenRevocationChecker(
            ObjectProvider<StringRedisTemplate> redisProvider,
            @Value("${slp.security.revocation.fail-closed-on-redis-error:true}") boolean failClosedOnRedisError
    ) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), failClosedOnRedisError);
    }

    public AiTokenRevocationChecker(StringRedisTemplate redis, boolean failClosedOnRedisError) {
        this.redis = redis;
        this.failClosedOnRedisError = failClosedOnRedisError;
    }

    public boolean isRevoked(String rawToken, Claims claims) {
        if (rawToken == null || rawToken.isBlank() || claims == null) {
            return false;
        }
        Long userId = AuthRevocationKeys.parsePositiveUserId(claims.getSubject());
        if (userId == null) {
            return true;
        }
        if (redis == null) {
            return false;
        }
        String tokenHash = AuthRevocationKeys.sha256Hex(rawToken);
        List<String> keys = List.of(
                AuthRevocationKeys.authBlacklist(tokenHash),
                AuthRevocationKeys.authUserDisabled(userId),
                AuthRevocationKeys.authRevokedBefore(userId)
        );
        try {
            List<String> values = redis.opsForValue().multiGet(keys);
            if (values == null || values.isEmpty()) {
                return false;
            }
            if (values.get(0) != null) {
                return true;
            }
            if (values.size() > 1 && "1".equals(values.get(1))) {
                return true;
            }
            if (values.size() > 2 && values.get(2) != null && !values.get(2).isBlank()) {
                long tokenIssuedAtMs = AuthRevocationKeys.resolveIssuedAtMillis(claims.get("iatMs"), claims.getIssuedAt());
                if (tokenIssuedAtMs > 0L) {
                    try {
                        long revokedBeforeMs = Long.parseLong(values.get(2).trim());
                        if (tokenIssuedAtMs < revokedBeforeMs) {
                            return true;
                        }
                    } catch (NumberFormatException ex) {
                        log.debug("Ignoring malformed revoked-before timestamp for userId={}", userId);
                    }
                }
            }
            return false;
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable during ai-service revocation check, failClosed={}, userId={}: {}",
                    failClosedOnRedisError, userId, ex.getMessage());
            return failClosedOnRedisError;
        }
    }
}
