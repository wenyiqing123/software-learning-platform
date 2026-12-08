package edu.wfust.learning.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;

/**
 * 跨微服务共享的 JWT 撤销与内部调用安全契约常量及辅助工具。
 * 保持零三方依赖，供 learning-service、ai-service 与 learning-gateway 统一使用。
 */
public final class AuthRevocationKeys {
    public static final String PREFIX = "slp:";
    public static final String INTERNAL_SERVICE_TOKEN_HEADER = "X-Internal-Service-Token";
    public static final String INTERNAL_EXPERIMENT_AUTHORITY = "INTERNAL_EXPERIMENT_CALL";

    private AuthRevocationKeys() {
    }

    public static String authRevokedBefore(long userId) {
        return PREFIX + "auth:revoked-before:" + userId;
    }

    public static String authBlacklist(String tokenHash) {
        return PREFIX + "auth:blacklist:" + (tokenHash == null ? "" : tokenHash);
    }

    public static String authUserDisabled(long userId) {
        return PREFIX + "auth:disabled:" + userId;
    }

    public static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    public static Long parsePositiveUserId(String subject) {
        if (subject == null || subject.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(subject.trim());
            return parsed > 0L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static boolean isAllowedRole(String role) {
        return "STUDENT".equals(role) || "ADMIN".equals(role);
    }

    public static long resolveIssuedAtMillis(Object iatMsClaim, Date issuedAt) {
        if (iatMsClaim instanceof Number num) {
            return num.longValue();
        }
        return issuedAt != null ? issuedAt.getTime() : 0L;
    }

    public static String resolveInternalServiceToken(String explicitToken, String jwtSecret) {
        if (explicitToken != null && !explicitToken.isBlank()) {
            return explicitToken.trim();
        }
        if (jwtSecret != null && !jwtSecret.isBlank()) {
            return sha256Hex("slp-internal-service:" + jwtSecret.trim());
        }
        return "";
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }
}
