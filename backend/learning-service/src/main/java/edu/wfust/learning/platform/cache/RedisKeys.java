package edu.wfust.learning.platform.cache;

import edu.wfust.learning.common.AuthRevocationKeys;

/**
 * 全项目统一 Redis Key 命名规范常量。
 * 所有 Key 均以 "slp:" 开头，严格匹配生产环境 ACL 前缀隔离策略 (~slp:*)。
 */
public final class RedisKeys {
    public static final String PREFIX = AuthRevocationKeys.PREFIX;

    private RedisKeys() {
    }

    public static String recommendation(long userId) {
        return PREFIX + "recommendation:" + userId;
    }

    public static String recommendation(long userId, String catalogVersion) {
        if (catalogVersion == null || catalogVersion.isBlank() || "v0".equals(catalogVersion)) {
            return recommendation(userId);
        }
        return PREFIX + "recommendation:" + catalogVersion.trim() + ":" + userId;
    }

    public static String dashboardOverview(long userId) {
        return PREFIX + "dashboard:overview:" + userId;
    }

    public static String dashboardOverview(long userId, String catalogVersion) {
        if (catalogVersion == null || catalogVersion.isBlank() || "v0".equals(catalogVersion)) {
            return dashboardOverview(userId);
        }
        return PREFIX + "dashboard:overview:" + catalogVersion.trim() + ":" + userId;
    }

    public static String catalogVersion() {
        return PREFIX + "ver:catalog";
    }

    public static String courseCatalog() {
        return PREFIX + "catalog:courses";
    }

    public static String courseOutline(String catalogVersion, long courseId) {
        String safeVersion = (catalogVersion == null || catalogVersion.isBlank()) ? "v0" : catalogVersion.trim();
        return PREFIX + "course:outline:" + safeVersion + ":" + courseId;
    }

    public static String knowledgePointCatalog(String catalogVersion, Long courseId) {
        String safeVersion = (catalogVersion == null || catalogVersion.isBlank()) ? "v0" : catalogVersion.trim();
        return PREFIX + "catalog:kp:" + safeVersion + ":" + (courseId == null ? "all" : courseId);
    }

    public static String publishedMicroLesson(String catalogVersion, long courseId, long sectionId) {
        String safeVersion = (catalogVersion == null || catalogVersion.isBlank()) ? "v0" : catalogVersion.trim();
        return PREFIX + "micro:pub:" + safeVersion + ":" + courseId + ":" + sectionId;
    }

    public static String userReportVersion(long userId) {
        return PREFIX + "ver:report:" + userId;
    }

    public static String userCheckinVersion(long userId) {
        return PREFIX + "ver:checkin:" + userId;
    }

    public static String checkinSummary(long userId, String userCheckinVer, String yearMonth) {
        String safeVer = (userCheckinVer == null || userCheckinVer.isBlank()) ? "v0" : userCheckinVer.trim();
        String safeMonth = yearMonth == null ? "" : yearMonth.trim();
        return PREFIX + "checkin:summary:" + userId + ":" + safeVer + ":" + safeMonth;
    }

    public static String learningReport(long userId, String userVer, String catalogVer, Long courseId, int days) {
        String safeUserVer = (userVer == null || userVer.isBlank()) ? "v0" : userVer.trim();
        String safeCatalogVer = (catalogVer == null || catalogVer.isBlank()) ? "v0" : catalogVer.trim();
        return PREFIX + "report:" + userId + ":" + safeUserVer + ":" + safeCatalogVer + ":" + (courseId == null ? "all" : courseId) + ":" + days;
    }

    public static String learningPortfolio(long userId, String userVer, String catalogVer, Long courseId, int days) {
        String safeUserVer = (userVer == null || userVer.isBlank()) ? "v0" : userVer.trim();
        String safeCatalogVer = (catalogVer == null || catalogVer.isBlank()) ? "v0" : catalogVer.trim();
        return PREFIX + "portfolio:" + userId + ":" + safeUserVer + ":" + safeCatalogVer + ":" + (courseId == null ? "all" : courseId) + ":" + days;
    }

    public static String esReconcileLock() {
        return PREFIX + "lock:es-reconcile";
    }

    public static String graphEntity(String normalizedEntity) {
        return PREFIX + "graph:entity:" + sha256Hex(normalizedEntity == null ? "" : normalizedEntity);
    }

    public static String graphEntity(int spaceId, String normalizedEntity) {
        if (spaceId <= 1) {
            return graphEntity(normalizedEntity);
        }
        return PREFIX + "graph:entity:s" + spaceId + ":" + sha256Hex(normalizedEntity == null ? "" : normalizedEntity);
    }

    public static String teachingDashboardVersion() {
        return PREFIX + "teaching:dashboard:ver";
    }

    public static String teachingDashboardVersion(Long courseId) {
        return courseId == null ? teachingDashboardVersion() : PREFIX + "teaching:dashboard:ver:" + courseId;
    }

    public static String teachingDashboard(Long courseId, int days, String version) {
        String safeVersion = (version == null || version.isBlank()) ? "v0" : version;
        return PREFIX + "teaching:dashboard:" + safeVersion + ":" + (courseId == null ? "all" : courseId) + ":" + days;
    }

    public static String learnerScaffoldSignal(long userId) {
        return PREFIX + "diag:scaffold:" + userId;
    }

    public static String wrongQuestionNoteSeedLock(long userId, long questionId) {
        return PREFIX + "lock:note-seed:" + userId + ":" + questionId;
    }

    public static String teacherQaNoteSeedLock(long userId, long ticketId) {
        return PREFIX + "lock:qa-note-seed:" + userId + ":" + ticketId;
    }

    public static String teacherQaSourceDocument(long ticketId) {
        return "教师答疑#" + ticketId;
    }

    public static String authRevokedBefore(long userId) {
        return AuthRevocationKeys.authRevokedBefore(userId);
    }

    public static String authBlacklist(String tokenHash) {
        return AuthRevocationKeys.authBlacklist(tokenHash);
    }

    public static String authUserDisabled(long userId) {
        return AuthRevocationKeys.authUserDisabled(userId);
    }

    public static String loginFailure(String principalHash) {
        return PREFIX + "auth:login-fail:" + principalHash;
    }

    public static String outboxRelayLock() {
        return PREFIX + "lock:outbox-relay";
    }

    public static String sha256Hex(String input) {
        return AuthRevocationKeys.sha256Hex(input);
    }
}
