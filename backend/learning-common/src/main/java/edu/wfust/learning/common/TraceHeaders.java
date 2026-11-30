package edu.wfust.learning.common;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 跨服务链路追踪请求头与 MDC 上下文常量及安全校验工具。
 */
public final class TraceHeaders {
    public static final String REQUEST_ID = "X-Request-Id";
    public static final String MDC_KEY = "traceId";
    public static final int MAX_LENGTH = 64;

    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private TraceHeaders() {
    }

    /**
     * 对入站链路追踪标识进行白名单清洗，防 CRLF 日志注入与超长头部污染；
     * 若为空或不合法，则生成新的无连字符 UUID。
     */
    public static String sanitizeOrGenerate(String raw) {
        if (raw != null) {
            String trimmed = raw.trim();
            if (!trimmed.isEmpty() && trimmed.length() <= MAX_LENGTH && SAFE_ID_PATTERN.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString().replace("-", "");
    }
}
