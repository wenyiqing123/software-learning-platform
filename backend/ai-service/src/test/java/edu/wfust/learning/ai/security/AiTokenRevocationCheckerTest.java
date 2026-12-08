package edu.wfust.learning.ai.security;

import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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
        List<String> keys = List.of(
                AuthRevocationKeys.authBlacklist(AuthRevocationKeys.sha256Hex(token)),
                AuthRevocationKeys.authUserDisabled(7L),
                AuthRevocationKeys.authRevokedBefore(7L)
        );
        Claims claims = Jwts.claims().subject("7").add("role", "STUDENT").add("iatMs", 1_000L).issuedAt(new Date(1_000L)).build();

        when(ops.multiGet(keys)).thenReturn(Arrays.asList(null, null, null));
        assertThat(checker.isRevoked(token, claims)).isFalse();

        when(ops.multiGet(keys)).thenReturn(Arrays.asList("1", null, null));
        assertThat(checker.isRevoked(token, claims)).isTrue();

        when(ops.multiGet(keys)).thenReturn(Arrays.asList(null, "1", null));
        assertThat(checker.isRevoked(token, claims)).isTrue();

        when(ops.multiGet(keys)).thenReturn(Arrays.asList(null, null, "1500"));
        assertThat(checker.isRevoked(token, claims)).isTrue();

        // 同毫秒重签发的新令牌允许放行（严格 < 判断）
        Claims reissuedSameMs = Jwts.claims().subject("7").add("role", "STUDENT").add("iatMs", 1_500L).build();
        when(ops.multiGet(keys)).thenReturn(Arrays.asList(null, null, "1500"));
        assertThat(checker.isRevoked(token, reissuedSameMs)).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsClosedWhenRedisThrowsAndRejectsNonPositiveSubject() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        Claims valid = Jwts.claims().subject("7").add("role", "STUDENT").build();
        List<String> keys = List.of(
                AuthRevocationKeys.authBlacklist(AuthRevocationKeys.sha256Hex("t1")),
                AuthRevocationKeys.authUserDisabled(7L),
                AuthRevocationKeys.authRevokedBefore(7L)
        );
        when(ops.multiGet(keys)).thenThrow(new IllegalStateException("redis down"));

        assertThat(new AiTokenRevocationChecker(redis, true).isRevoked("t1", valid)).isTrue();
        assertThat(new AiTokenRevocationChecker(redis, false).isRevoked("t1", valid)).isFalse();
        assertThat(new AiTokenRevocationChecker(redis, false).isRevoked("t1", Jwts.claims().subject("admin").build())).isTrue();
    }
}
