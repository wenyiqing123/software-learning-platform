package edu.wfust.learning.common;

/**
 * 跨网关与业务服务统一的标准异常错误码常量。
 */
public final class ErrorCodes {
    public static final String REQUEST_REJECTED = "REQUEST_REJECTED";
    public static final String INVALID_INPUT = "INVALID_INPUT";
    public static final String INVALID_PARAMETER = "INVALID_PARAMETER";
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String DATA_CONFLICT = "DATA_CONFLICT";
    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String FORBIDDEN = "FORBIDDEN";
    public static final String RATE_LIMITED = "RATE_LIMITED";
    public static final String KNOWLEDGE_UNAVAILABLE = "KNOWLEDGE_UNAVAILABLE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String INVALID_AI_REQUEST = "INVALID_AI_REQUEST";
    public static final String AI_INTERNAL_ERROR = "AI_INTERNAL_ERROR";

    private ErrorCodes() {
    }
}
