package edu.wfust.learning.gateway;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 网关层共享 JWT 吊销与账号禁用检查器（Reactive Redis）：
 * 检查令牌黑名单、管理员禁用标志以及用户维度最小有效签发时间，并在 Redis 故障时默认 Fail-Closed。
 */
@Component
public class GatewayTokenRevocationChecker {
    private static final Logger log = LoggerFactory.getLogger(GatewayTokenRevocationChecker.class);
    private static final Duration REDIS_TIMEOUT = Duration.ofMillis(800);

    private final ReactiveStringRedisTemplate redis;
    private final boolean failClosedOnRedisError;

    @Autowired
    public GatewayTokenRevocationChecker(
            ObjectProvider<ReactiveStringRedisTemplate> redisProvider,
            @Value("${slp.security.revocation.fail-closed-on-redis-error:true}") boolean failClosedOnRedisError
    ) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), failClosedOnRedisError);
    }

    public GatewayTokenRevocationChecker(ReactiveStringRedisTemplate redis, boolean failClosedOnRedisError) {
        this.redis = redis;
        this.failClosedOnRedisError = failClosedOnRedisError;
    }

    public Mono<Boolean> isRevoked(String rawToken, Claims claims) {
        if (rawToken == null || rawToken.isBlank() || claims == null) {
            return Mono.just(false);
        }
        if (redis == null) {
            return Mono.just(false);
        }

        String tokenHash = AuthRevocationKeys.sha256Hex(rawToken);
        Long userId = AuthRevocationKeys.parsePositiveUserId(claims.getSubject());
        List<String> keys = new ArrayList<>(3);
        keys.add(AuthRevocationKeys.authBlacklist(tokenHash));
        if (userId != null) {
            keys.add(AuthRevocationKeys.authUserDisabled(userId));
            keys.add(AuthRevocationKeys.authRevokedBefore(userId));
        }

        return redis.opsForValue().multiGet(keys)
                .timeout(REDIS_TIMEOUT)
                .map(values -> evaluateValues(values, claims, userId))
                .defaultIfEmpty(false)
                .onErrorResume(ex -> {
                    log.warn("Redis unavailable during gateway revocation check, failClosed={}, subject={}: {}",
                            failClosedOnRedisError, claims.getSubject(), ex.getMessage());
                    return Mono.just(failClosedOnRedisError);
                });
    }

    private boolean evaluateValues(List<String> values, Claims claims, Long userId) {
        if (values == null || values.isEmpty()) {
            return false;
        }
        if (values.get(0) != null) {
            return true;
        }
        if (userId == null) {
            return false;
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
                    log.debug("Ignoring malformed revoked-before timestamp in gateway for userId={}", userId);
                }
            }
        }
        return false;
    }
}
