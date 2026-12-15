package edu.wfust.learning.gateway;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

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
        ReactiveValueOperations<String, String> ops = redis.opsForValue();
        if (ops == null) {
            return Mono.just(false);
        }

        String tokenHash = AuthRevocationKeys.sha256Hex(rawToken);
        Long userId = AuthRevocationKeys.parsePositiveUserId(claims.getSubject());
        String blacklistKey = AuthRevocationKeys.authBlacklist(tokenHash);

        // 严格仅使用单键 GET，严禁 MGET，兼容仅放行 +get +set +del +ping +hello +info 的生产 ACL
        Mono<List<String>> valuesMono = userId == null
                ? getOptional(ops, blacklistKey).map(v -> Collections.singletonList(v.orElse(null)))
                : Mono.zip(
                        getOptional(ops, blacklistKey),
                        getOptional(ops, AuthRevocationKeys.authUserDisabled(userId)),
                        getOptional(ops, AuthRevocationKeys.authRevokedBefore(userId))
                ).map(tuple -> Arrays.asList(
                        tuple.getT1().orElse(null),
                        tuple.getT2().orElse(null),
                        tuple.getT3().orElse(null)
                ));

        return valuesMono
                .timeout(REDIS_TIMEOUT)
                .map(values -> evaluateValues(values, claims, userId))
                .defaultIfEmpty(false)
                .onErrorResume(ex -> {
                    log.warn("Redis unavailable during gateway revocation check, failClosed={}, subject={}: {}",
                            failClosedOnRedisError, claims.getSubject(), ex.getMessage());
                    return Mono.just(failClosedOnRedisError);
                });
    }

    private static Mono<Optional<String>> getOptional(ReactiveValueOperations<String, String> ops, String key) {
        Mono<String> mono = ops.get(key);
        if (mono == null) {
            return Mono.just(Optional.empty());
        }
        return mono.map(Optional::of).defaultIfEmpty(Optional.empty());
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
