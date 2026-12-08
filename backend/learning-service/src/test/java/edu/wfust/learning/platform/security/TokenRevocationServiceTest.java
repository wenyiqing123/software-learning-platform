package edu.wfust.learning.platform.security;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.SysUserEntity;
import edu.wfust.learning.platform.mapper.SysUserMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TokenRevocationServiceTest {

    @Test
    void revokesOlderTokensAcrossPasswordResetWhileAllowingFreshlyIssuedTokensAndBlacklist() {
        var jwtService = new JwtService("test-secret-key-at-least-32-bytes-long", 20);
        var user = new SysUserEntity();
        user.setId(42L);
        user.setUsername("student42");
        user.setRole("STUDENT");

        String oldToken = jwtService.issue(user);
        Claims oldClaims = jwtService.parse(oldToken);
        long oldIatMs = oldClaims.get("iatMs", Number.class).longValue();

        // 模拟改密发生于旧令牌签发 5 秒后
        Clock clockAtRevoke = Clock.fixed(Instant.ofEpochMilli(oldIatMs + 5_000L), ZoneOffset.UTC);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(ops);
        var cache = new RedisCacheClient(redis, JsonMapper.builder().build(), true);

        var revocation = new TokenRevocationService(cache, clockAtRevoke, Duration.ofMinutes(20));
        revocation.revokeAllUserTokens(42L, Duration.ofMinutes(20));
        assertThat(revocation.isRevoked(oldToken, oldClaims)).isTrue();

        // 签发时刻 >= revokedBeforeMs 的新令牌应放行
        Claims freshClaims = Jwts.claims()
                .subject("42")
                .add("iatMs", oldIatMs + 5_000L)
                .issuedAt(new Date(oldIatMs + 5_000L))
                .expiration(new Date(oldIatMs + 600_000L))
                .build();
        assertThat(revocation.isRevoked("fresh-token", freshClaims)).isFalse();

        // 登出后单个未过期令牌立即拉黑
        revocation.blacklistToken("fresh-token", Instant.ofEpochMilli(oldIatMs + 600_000L));
        assertThat(revocation.isRevoked("fresh-token", freshClaims)).isTrue();
    }

    @Test
    void fallsBackToBoundedLocalStoreWhenRedisIsUnavailableAndFailsClosedForUnverifiedTokens() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(ops);
        doThrow(new RuntimeException("redis offline")).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.get(anyString())).thenThrow(new RuntimeException("redis offline"));

        long baseMs = 1_796_000_000_000L;
        var cache = new RedisCacheClient(redis, JsonMapper.builder().build(), true);
        var revocation = new TokenRevocationService(cache, Clock.fixed(Instant.ofEpochMilli(baseMs), ZoneOffset.UTC), Duration.ofMinutes(20));

        revocation.blacklistToken("logout-token", Instant.ofEpochMilli(baseMs + 60_000L));
        Claims claims = Jwts.claims().subject("10").add("iatMs", baseMs - 10_000L).build();
        assertThat(revocation.isRevoked("logout-token", claims)).isTrue();

        revocation.revokeAllUserTokens(10L);
        assertThat(revocation.isRevoked("another-old-token", claims)).isTrue();

        // 当 Redis 已启用却发生读故障时，未知令牌同样 fail-closed 拒绝放行
        Claims unverifiedFresh = Jwts.claims()
                .subject("11")
                .add("iatMs", baseMs + 10_000L)
                .expiration(new Date(baseMs + 600_000L))
                .build();
        assertThat(revocation.isRevoked("unverified-fresh-token", unverifiedFresh)).isTrue();
        assertThat(RedisKeys.authBlacklist("abc")).startsWith("slp:auth:blacklist:");
        assertThat(RedisKeys.authUserDisabled(10L)).isEqualTo("slp:auth:disabled:10");
    }

    @Test
    void evictsOldestEntriesWithoutClearingAllRevocationsWhenCapacityExceeded() {
        long baseMs = 1_796_000_000_000L;
        var revocation = new TokenRevocationService(
                null, null, Clock.fixed(Instant.ofEpochMilli(baseMs), ZoneOffset.UTC),
                Duration.ofMinutes(20), true, 16);

        for (int i = 0; i < 30; i++) {
            revocation.blacklistToken("token-" + i, Instant.ofEpochMilli(baseMs + 60_000L + i * 1_000L));
        }

        assertThat(revocation.localBlacklistSize()).isLessThanOrEqualTo(16);
        Claims freshClaims = Jwts.claims().subject("99").add("iatMs", baseMs).build();
        // 最新加入黑名单的令牌绝不会因为超容全清而复活
        assertThat(revocation.isRevoked("token-29", freshClaims)).isTrue();
        assertThat(revocation.isRevoked("token-25", freshClaims)).isTrue();
    }

    @Test
    void rejectsDisabledUsersViaRedisAndDatabaseFallback() {
        long baseMs = 1_796_000_000_000L;
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysUserEntity disabledUser = new SysUserEntity();
        disabledUser.setId(77L);
        disabledUser.setEnabled(false);
        when(userMapper.selectById(77L)).thenReturn(disabledUser);

        var revocation = new TokenRevocationService(
                null, userMapper, Clock.fixed(Instant.ofEpochMilli(baseMs), ZoneOffset.UTC),
                Duration.ofMinutes(20), true, 64);

        Claims claims = Jwts.claims().subject("77").add("iatMs", baseMs + 1_000L).build();
        assertThat(revocation.isRevoked("token-77", claims)).isTrue();
        verify(userMapper).selectById(77L);

        // 启用后配合 markUserDisabled(false) 清除封禁缓存
        disabledUser.setEnabled(true);
        revocation.markUserDisabled(77L, false);
        assertThat(revocation.isRevoked("token-77", claims)).isFalse();
    }
}
