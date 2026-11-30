package edu.wfust.learning.platform.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 全项目统一 Redis Key 命名规范常量。
 * 所有 Key 均以 "slp:" 开头，严格匹配生产环境 ACL 前缀隔离策略 (~slp:*)。
 */
public final class RedisKeys {
    public static final String PREFIX = "slp:";

    private RedisKeys() {
    }

    public static String recommendation(long userId) {
        return PREFIX + "recommendation:" + userId;
    }

    public static String dashboardOverview(long userId) {
        return PREFIX + "dashboard:overview:" + userId;
    }

    public static String courseCatalog() {
        return PREFIX + "catalog:courses";
    }

    public static String graphEntity(String normalizedEntity) {
        return PREFIX + "graph:entity:" + sha256Hex(normalizedEntity == null ? "" : normalizedEntity);
    }

    public static String teachingDashboardVersion() {
        return PREFIX + "teaching:dashboard:ver";
    }

    public static String teachingDashboard(Long courseId, int days, String version) {
        String safeVersion = (version == null || version.isBlank()) ? "v0" : version;
        return PREFIX + "teaching:dashboard:" + safeVersion + ":" + (courseId == null ? "all" : courseId) + ":" + days;
    }

    public static String authRevokedBefore(long userId) {
        return PREFIX + "auth:revoked-before:" + userId;
    }

    public static String authBlacklist(String tokenHash) {
        return PREFIX + "auth:blacklist:" + tokenHash;
    }

    public static String loginFailure(String principalHash) {
        return PREFIX + "auth:login-fail:" + principalHash;
    }

    public static String outboxRelayLock() {
        return PREFIX + "lock:outbox-relay";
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
}
