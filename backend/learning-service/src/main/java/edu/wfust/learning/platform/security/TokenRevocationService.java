package edu.wfust.learning.platform.security;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import io.jsonwebtoken.Claims;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 基于 Redis（辅以有界内存兜底）的 JWT 主动吊销服务：
 * - 登出时拉黑单个未过期 Access Token（按令牌 SHA-256 摘要存储）；
 * - 改密/停用/改角色/强制下线时记录用户维度的最小有效签发时间（revokedBeforeMs），
 *   即刻失效该用户所有历史 Access Token，同时允许重新登录后签发的新 Token 正常通行。
 */
@Service
public class TokenRevocationService {
    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);
    private static final int MAX_LOCAL_ENTRIES = 4096;

    private final RedisCacheClient cache;
    private final Clock clock;
    private final Duration defaultMaxTokenTtl;
    private final ConcurrentHashMap<String, Long> localBlacklistUntilMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, RevokedUserRecord> localUserRevokedBefore = new ConcurrentHashMap<>();

    public TokenRevocationService() {
        this((RedisCacheClient) null, Clock.systemUTC(), Duration.ofMinutes(20));
    }

    TokenRevocationService(RedisCacheClient cache, Clock clock, Duration defaultMaxTokenTtl) {
        this.cache = cache;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.defaultMaxTokenTtl = normalizeTtl(defaultMaxTokenTtl);
    }

    @Autowired
    public TokenRevocationService(
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<Clock> clockProvider,
            @Value("${security.jwt.expiration-minutes:20}") long expirationMinutes) {
        this(
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                clockProvider == null || clockProvider.getIfAvailable() == null ? Clock.systemUTC() : clockProvider.getIfAvailable(),
                Duration.ofMinutes(Math.max(1L, expirationMinutes))
        );
    }

    public void revokeAllUserTokens(long userId) {
        revokeAllUserTokens(userId, defaultMaxTokenTtl);
    }

    public void revokeAllUserTokens(long userId, Duration maxTokenTtl) {
        Duration ttl = normalizeTtl(maxTokenTtl).plusMinutes(5);
        long revokedBeforeMs = clock.millis();
        long expireAtMs = revokedBeforeMs + ttl.toMillis();

        cleanupLocalIfOversized(revokedBeforeMs);
        localUserRevokedBefore.put(userId, new RevokedUserRecord(revokedBeforeMs, expireAtMs));

        if (cache != null) {
            cache.setString(RedisKeys.authRevokedBefore(userId), Long.toString(revokedBeforeMs), ttl);
        }
    }

    public void blacklistToken(String rawToken, Instant expiresAt) {
        if (rawToken == null || rawToken.isBlank() || expiresAt == null) {
            return;
        }
        long nowMs = clock.millis();
        long remainingMs = expiresAt.toEpochMilli() - nowMs;
        if (remainingMs <= 0L) {
            return;
        }
        String tokenHash = RedisKeys.sha256Hex(rawToken);
        cleanupLocalIfOversized(nowMs);
        localBlacklistUntilMs.put(tokenHash, expiresAt.toEpochMilli());

        if (cache != null) {
            cache.setString(RedisKeys.authBlacklist(tokenHash), "1", Duration.ofMillis(remainingMs));
        }
    }

    public boolean isRevoked(String rawToken, Claims claims) {
        if (rawToken == null || claims == null) {
            return false;
        }
        long nowMs = clock.millis();
        String tokenHash = RedisKeys.sha256Hex(rawToken);

        Long localUntil = localBlacklistUntilMs.get(tokenHash);
        if (localUntil != null) {
            if (localUntil > nowMs) {
                return true;
            }
            localBlacklistUntilMs.remove(tokenHash, localUntil);
        }

        if (cache != null && cache.getString(RedisKeys.authBlacklist(tokenHash)).isPresent()) {
            return true;
        }

        Long userId = parseUserId(claims.getSubject());
        if (userId == null) {
            return false;
        }

        long tokenIssuedAtMs = resolveIssuedAtMillis(claims);
        if (tokenIssuedAtMs <= 0L) {
            return false;
        }

        long effectiveRevokedBeforeMs = 0L;
        RevokedUserRecord localUserRecord = localUserRevokedBefore.get(userId);
        if (localUserRecord != null) {
            if (localUserRecord.expireAtMs() > nowMs) {
                effectiveRevokedBeforeMs = localUserRecord.revokedBeforeMs();
            } else {
                localUserRevokedBefore.remove(userId, localUserRecord);
            }
        }

        if (cache != null) {
            var redisValue = cache.getString(RedisKeys.authRevokedBefore(userId));
            if (redisValue.isPresent()) {
                try {
                    long parsed = Long.parseLong(redisValue.get().trim());
                    effectiveRevokedBeforeMs = Math.max(effectiveRevokedBeforeMs, parsed);
                } catch (NumberFormatException ex) {
                    log.debug("Ignoring malformed revoked-before timestamp for userId={}", userId);
                }
            }
        }

        // 严格采用 <：历史令牌的签发时刻早于吊销时刻即视为失效，而改密同毫秒重新签发的新令牌放行
        return effectiveRevokedBeforeMs > 0L && tokenIssuedAtMs < effectiveRevokedBeforeMs;
    }

    private void cleanupLocalIfOversized(long nowMs) {
        if (localBlacklistUntilMs.size() > MAX_LOCAL_ENTRIES) {
            localBlacklistUntilMs.entrySet().removeIf(entry -> entry.getValue() <= nowMs);
            if (localBlacklistUntilMs.size() > MAX_LOCAL_ENTRIES) {
                localBlacklistUntilMs.clear();
            }
        }
        if (localUserRevokedBefore.size() > MAX_LOCAL_ENTRIES) {
            localUserRevokedBefore.entrySet().removeIf(entry -> entry.getValue().expireAtMs() <= nowMs);
            if (localUserRevokedBefore.size() > MAX_LOCAL_ENTRIES) {
                localUserRevokedBefore.clear();
            }
        }
    }

    private static Duration normalizeTtl(Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            return Duration.ofMinutes(20);
        }
        return ttl;
    }

    private static Long parseUserId(String subject) {
        if (subject == null || subject.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(subject);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static long resolveIssuedAtMillis(Claims claims) {
        Object rawIatMs = claims.get("iatMs");
        if (rawIatMs instanceof Number num) {
            return num.longValue();
        }
        Date issuedAt = claims.getIssuedAt();
        return issuedAt == null ? 0L : issuedAt.getTime();
    }

    private record RevokedUserRecord(long revokedBeforeMs, long expireAtMs) { }
}
