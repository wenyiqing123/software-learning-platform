package edu.wfust.learning.ai.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiTokenRevocationCheckerTest {

    @Test
    @SuppressWarnings("unchecked")
    void detectsBlacklistDisabledUserAndRevokedBeforeAcrossServices() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        AiTokenRevocationChecker checker = new AiTokenRevocationChecker(redis, true);

        String token = "jwt-sample-1";
        String blacklistKey = AuthRevocationKeys.authBlacklist(AuthRevocationKeys.sha256Hex(token));
        String disabledKey = AuthRevocationKeys.authUserDisabled(7L);
        String revokedBeforeKey = AuthRevocationKeys.authRevokedBefore(7L);
        Claims claims = Jwts.claims().subject("7").add("role", "STUDENT").add("iatMs", 1_000L).issuedAt(new Date(1_000L)).build();

        when(ops.get(blacklistKey)).thenReturn(null);
        when(ops.get(disabledKey)).thenReturn(null);
        when(ops.get(revokedBeforeKey)).thenReturn(null);
        assertThat(checker.isRevoked(token, claims)).isFalse();

        when(ops.get(blacklistKey)).thenReturn("1");
        assertThat(checker.isRevoked(token, claims)).isTrue();

        when(ops.get(blacklistKey)).thenReturn(null);
        when(ops.get(disabledKey)).thenReturn("1");
        assertThat(checker.isRevoked(token, claims)).isTrue();

        when(ops.get(disabledKey)).thenReturn(null);
        when(ops.get(revokedBeforeKey)).thenReturn("1500");
        assertThat(checker.isRevoked(token, claims)).isTrue();

        // 同毫秒重签发的新令牌允许放行（严格 < 判断）
        Claims reissuedSameMs = Jwts.claims().subject("7").add("role", "STUDENT").add("iatMs", 1_500L).build();
        when(ops.get(revokedBeforeKey)).thenReturn("1500");
        assertThat(checker.isRevoked(token, reissuedSameMs)).isFalse();

        // 严禁调用 MGET / EXISTS（兼容生产 Redis 最小权限 ACL）
        verify(ops, never()).multiGet(anyCollection());
        verify(redis, never()).hasKey(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWhenRedisThrowsAndRejectsNonPositiveSubject() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        Claims valid = Jwts.claims().subject("7").add("role", "STUDENT").build();
        when(ops.get(anyString())).thenThrow(new IllegalStateException("redis down"));

        assertThat(new AiTokenRevocationChecker(redis, true).isRevoked("t1", valid)).isTrue();
        assertThat(new AiTokenRevocationChecker(redis, false).isRevoked("t1", valid)).isFalse();
        assertThat(new AiTokenRevocationChecker(redis, false).isRevoked("t1", Jwts.claims().subject("admin").build())).isTrue();

        verify(ops, never()).multiGet(anyCollection());
        verify(redis, never()).hasKey(anyString());
    }
}
