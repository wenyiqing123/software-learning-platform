package edu.wfust.learning.common;

import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

class AuthRevocationKeysTest {
    @Test
    void formatsConsistentRevocationKeysAndHashes() {
        assertThat(AuthRevocationKeys.authRevokedBefore(42L)).isEqualTo("slp:auth:revoked-before:42");
        assertThat(AuthRevocationKeys.authUserDisabled(42L)).isEqualTo("slp:auth:disabled:42");
        assertThat(AuthRevocationKeys.authBlacklist("abc")).isEqualTo("slp:auth:blacklist:abc");
        assertThat(AuthRevocationKeys.sha256Hex("token-1")).hasSize(64);
    }

    @Test
    void validatesPositiveUserIdRolesAndIssuedAtMillis() {
        assertThat(AuthRevocationKeys.parsePositiveUserId("12")).isEqualTo(12L);
        assertThat(AuthRevocationKeys.parsePositiveUserId(" 0 ")).isNull();
        assertThat(AuthRevocationKeys.parsePositiveUserId("-5")).isNull();
        assertThat(AuthRevocationKeys.parsePositiveUserId("admin")).isNull();

        assertThat(AuthRevocationKeys.isAllowedRole("STUDENT")).isTrue();
        assertThat(AuthRevocationKeys.isAllowedRole("ADMIN")).isTrue();
        assertThat(AuthRevocationKeys.isAllowedRole("SUPER_ADMIN")).isFalse();
        assertThat(AuthRevocationKeys.isAllowedRole(null)).isFalse();

        assertThat(AuthRevocationKeys.resolveIssuedAtMillis(123456L, new Date(999L))).isEqualTo(123456L);
        assertThat(AuthRevocationKeys.resolveIssuedAtMillis(null, new Date(999L))).isEqualTo(999L);
        assertThat(AuthRevocationKeys.resolveIssuedAtMillis(null, null)).isEqualTo(0L);
    }

    @Test
    void derivesInternalServiceTokenAndComparesInConstantTime() {
        assertThat(AuthRevocationKeys.resolveInternalServiceToken(" explicit-tok ", "jwt-secret"))
                .isEqualTo("explicit-tok");
        String derived1 = AuthRevocationKeys.resolveInternalServiceToken("", "jwt-secret");
        String derived2 = AuthRevocationKeys.resolveInternalServiceToken(null, " jwt-secret ");
        assertThat(derived1).hasSize(64).isEqualTo(derived2);
        assertThat(AuthRevocationKeys.resolveInternalServiceToken("", "")).isEmpty();

        assertThat(AuthRevocationKeys.constantTimeEquals("abc123", "abc123")).isTrue();
        assertThat(AuthRevocationKeys.constantTimeEquals("abc123", "abc124")).isFalse();
        assertThat(AuthRevocationKeys.constantTimeEquals("", "")).isFalse();
        assertThat(AuthRevocationKeys.constantTimeEquals(null, "abc")).isFalse();
    }
}
