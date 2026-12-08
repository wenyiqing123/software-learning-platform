package edu.wfust.learning.platform.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.SysUserEntity;
import edu.wfust.learning.platform.mapper.SysUserMapper;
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
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToLongFunction;

/**
 * 基于 Redis（辅以有界淘汰本地表与数据库禁用状态兜底）的 JWT 主动吊销服务：
 * - 登出时拉黑单个未过期 Access Token（按令牌 SHA-256 摘要存储）；
 * - 改密/停用/改角色/强制下线时记录用户维度的最小有效签发时间（revokedBeforeMs）及禁用标记；
 * - 本地容器严格按过期与最早到期淘汰（绝不 .clear() 全清）；Redis 异常时支持 Fail-Closed + DB 校验。
 */
@Service
public class TokenRevocationService {
    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);
    private static final int MAX_LOCAL_ENTRIES = 4096;
    private static final Duration DISABLED_USER_CACHE_TTL = Duration.ofDays(7);
    private static final long DB_USER_STATUS_CACHE_MS = 5_000L;

    private final RedisCacheClient cache;
    private final SysUserMapper sysUserMapper;
    private final Clock clock;
    private final Duration defaultMaxTokenTtl;
    private final boolean failClosedOnRedisError;
    private final int maxLocalEntries;
    private final ConcurrentHashMap<String, Long> localBlacklistUntilMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, RevokedUserRecord> localUserRevokedBefore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> localDisabledUsersUntilMs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, UserEnabledSnapshot> localUserEnabledCache = new ConcurrentHashMap<>();

    public TokenRevocationService() {
        this((RedisCacheClient) null, (SysUserMapper) null, Clock.systemUTC(), Duration.ofMinutes(20), true, MAX_LOCAL_ENTRIES);
    }

    TokenRevocationService(RedisCacheClient cache, Clock clock, Duration defaultMaxTokenTtl) {
        this(cache, null, clock, defaultMaxTokenTtl, true, MAX_LOCAL_ENTRIES);
    }

    TokenRevocationService(RedisCacheClient cache,
                           SysUserMapper sysUserMapper,
                           Clock clock,
                           Duration defaultMaxTokenTtl,
                           boolean failClosedOnRedisError) {
        this(cache, sysUserMapper, clock, defaultMaxTokenTtl, failClosedOnRedisError, MAX_LOCAL_ENTRIES);
    }

    TokenRevocationService(RedisCacheClient cache,
                           SysUserMapper sysUserMapper,
                           Clock clock,
                           Duration defaultMaxTokenTtl,
                           boolean failClosedOnRedisError,
                           int maxLocalEntries) {
        this.cache = cache;
        this.sysUserMapper = sysUserMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.defaultMaxTokenTtl = normalizeTtl(defaultMaxTokenTtl);
        this.failClosedOnRedisError = failClosedOnRedisError;
        this.maxLocalEntries = Math.max(8, maxLocalEntries);
    }

    @Autowired
    public TokenRevocationService(
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<SysUserMapper> sysUserMapperProvider,
            ObjectProvider<Clock> clockProvider,
            @Value("${security.jwt.expiration-minutes:20}") long expirationMinutes,
            @Value("${slp.security.revocation.fail-closed-on-redis-error:true}") boolean failClosedOnRedisError) {
        this(
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                sysUserMapperProvider == null ? null : sysUserMapperProvider.getIfAvailable(),
                clockProvider == null || clockProvider.getIfAvailable() == null ? Clock.systemUTC() : clockProvider.getIfAvailable(),
                Duration.ofMinutes(Math.max(1L, expirationMinutes)),
                failClosedOnRedisError,
                MAX_LOCAL_ENTRIES
        );
    }

    public void revokeAllUserTokens(long userId) {
        revokeAllUserTokens(userId, defaultMaxTokenTtl);
    }

    public void revokeAllUserTokens(long userId, Duration maxTokenTtl) {
        Duration ttl = normalizeTtl(maxTokenTtl).plusMinutes(5);
        long revokedBeforeMs = clock.millis();
        long expireAtMs = revokedBeforeMs + ttl.toMillis();

        evictIfNeeded(localUserRevokedBefore, RevokedUserRecord::expireAtMs, nowMs(revokedBeforeMs));
        localUserRevokedBefore.put(userId, new RevokedUserRecord(revokedBeforeMs, expireAtMs));
        localUserEnabledCache.remove(userId);

        if (cache != null) {
            cache.setString(RedisKeys.authRevokedBefore(userId), Long.toString(revokedBeforeMs), ttl);
        }
    }

    public void markUserDisabled(long userId, boolean disabled) {
        long nowMs = clock.millis();
        localUserEnabledCache.remove(userId);
        if (disabled) {
            evictIfNeeded(localDisabledUsersUntilMs, Long::longValue, nowMs);
            localDisabledUsersUntilMs.put(userId, nowMs + DISABLED_USER_CACHE_TTL.toMillis());
            if (cache != null) {
                cache.setString(RedisKeys.authUserDisabled(userId), "1", DISABLED_USER_CACHE_TTL);
            }
            revokeAllUserTokens(userId, defaultMaxTokenTtl);
        } else {
            localDisabledUsersUntilMs.remove(userId);
            if (cache != null) {
                cache.delete(RedisKeys.authUserDisabled(userId));
            }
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
        String tokenHash = AuthRevocationKeys.sha256Hex(rawToken);
        evictIfNeeded(localBlacklistUntilMs, Long::longValue, nowMs);
        localBlacklistUntilMs.put(tokenHash, expiresAt.toEpochMilli());

        if (cache != null) {
            cache.setString(RedisKeys.authBlacklist(tokenHash), "1", Duration.ofMillis(remainingMs));
        }
    }

    public boolean isRevoked(String rawToken, Claims claims) {
        if (rawToken == null || claims == null) {
            return false;
        }
        Long userId = AuthRevocationKeys.parsePositiveUserId(claims.getSubject());
        if (userId == null) {
            return true;
        }
        long nowMs = clock.millis();
        String tokenHash = AuthRevocationKeys.sha256Hex(rawToken);

        Long localUntil = localBlacklistUntilMs.get(tokenHash);
        if (localUntil != null) {
            if (localUntil > nowMs) {
                return true;
            }
            localBlacklistUntilMs.remove(tokenHash, localUntil);
        }

        Long localDisabledUntil = localDisabledUsersUntilMs.get(userId);
        if (localDisabledUntil != null) {
            if (localDisabledUntil > nowMs) {
                return true;
            }
            localDisabledUsersUntilMs.remove(userId, localDisabledUntil);
        }

        if (isUserDisabledInDb(userId, nowMs)) {
            return true;
        }

        if (cache != null) {
            var blacklistRead = cache.readStringStatus(RedisKeys.authBlacklist(tokenHash));
            if (blacklistRead.unavailable() && failClosedOnRedisError) {
                log.warn("Redis unavailable during token blacklist check, failing closed for userId={}", userId);
                return true;
            }
            if (blacklistRead.value() != null) {
                return true;
            }

            var disabledRead = cache.readStringStatus(RedisKeys.authUserDisabled(userId));
            if (disabledRead.unavailable() && failClosedOnRedisError) {
                log.warn("Redis unavailable during user disabled check, failing closed for userId={}", userId);
                return true;
            }
            if ("1".equals(disabledRead.value())) {
                return true;
            }
        }

        long tokenIssuedAtMs = AuthRevocationKeys.resolveIssuedAtMillis(claims.get("iatMs"), claims.getIssuedAt());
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
            var redisRead = cache.readStringStatus(RedisKeys.authRevokedBefore(userId));
            if (redisRead.unavailable() && failClosedOnRedisError) {
                log.warn("Redis unavailable during revoked-before check, failing closed for userId={}", userId);
                return true;
            }
            if (redisRead.value() != null) {
                try {
                    long parsed = Long.parseLong(redisRead.value().trim());
                    effectiveRevokedBeforeMs = Math.max(effectiveRevokedBeforeMs, parsed);
                } catch (NumberFormatException ex) {
                    log.debug("Ignoring malformed revoked-before timestamp for userId={}", userId);
                }
            }
        }

        // 严格采用 <：历史令牌的签发时刻早于吊销时刻即视为失效，而改密同毫秒重新签发的新令牌放行
        return effectiveRevokedBeforeMs > 0L && tokenIssuedAtMs < effectiveRevokedBeforeMs;
    }

    int localBlacklistSize() {
        return localBlacklistUntilMs.size();
    }

    private boolean isUserDisabledInDb(long userId, long nowMs) {
        if (sysUserMapper == null) {
            return false;
        }
        UserEnabledSnapshot cachedStatus = localUserEnabledCache.get(userId);
        if (cachedStatus != null && cachedStatus.expireAtMs() > nowMs) {
            return !cachedStatus.enabled();
        }
        try {
            SysUserEntity entity = sysUserMapper.selectById(userId);
            boolean enabled = entity != null && Boolean.TRUE.equals(entity.getEnabled());
            evictIfNeeded(localUserEnabledCache, UserEnabledSnapshot::expireAtMs, nowMs);
            localUserEnabledCache.put(userId, new UserEnabledSnapshot(enabled, nowMs + DB_USER_STATUS_CACHE_MS));
            return !enabled;
        } catch (RuntimeException ex) {
            log.warn("Database user status check failed for userId={}, failing closed: {}", userId, ex.getMessage());
            return true;
        }
    }

    private <K, V> void evictIfNeeded(ConcurrentHashMap<K, V> map, ToLongFunction<V> expiryExtractor, long nowMs) {
        if (map.size() < maxLocalEntries) {
            return;
        }
        map.entrySet().removeIf(entry -> expiryExtractor.applyAsLong(entry.getValue()) <= nowMs);
        int overshoot = map.size() - maxLocalEntries + 1;
        if (overshoot <= 0) {
            return;
        }
        // 仅按到期时间从早到晚淘汰超出容量的最旧条目，绝不执行 map.clear() 全清
        map.entrySet().stream()
                .sorted(Comparator.comparingLong(entry -> expiryExtractor.applyAsLong(entry.getValue())))
                .limit(overshoot)
                .forEach(entry -> map.remove(entry.getKey(), entry.getValue()));
    }

    private static long nowMs(long candidate) {
        return candidate;
    }

    private static Duration normalizeTtl(Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            return Duration.ofMinutes(20);
        }
        return ttl;
    }

    private record RevokedUserRecord(long revokedBeforeMs, long expireAtMs) { }

    private record UserEnabledSnapshot(boolean enabled, long expireAtMs) { }
}
