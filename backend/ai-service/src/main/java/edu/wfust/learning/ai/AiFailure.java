package edu.wfust.learning.ai;

import org.springframework.http.HttpStatus;

/** Only fixed, public messages belong here; upstream bodies must never be returned. */
public class AiFailure extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final boolean configured;

    public AiFailure(HttpStatus status, String code, String message, boolean configured) {
        this(status, code, message, configured, null);
    }
    public AiFailure(HttpStatus status, String code, String message, boolean configured, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.configured = configured;
    }
    public HttpStatus status() { return status; }
    public String code() { return code; }
    public boolean configured() { return configured; }
    public static AiFailure model(Throwable cause) {
        if (hasCauseKeyword(cause, "413", "prompt exceeds", "token limit", "context length", "too large")) {
            return new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "AI_PROMPT_TOO_LONG",
                    "上传的文件或对话内容过长，超出模型单次处理上限，请精简附件或分批发送。", true, cause);
        }
        if (hasCauseKeyword(cause, "401", "invalid_api_key", "authentication", "unauthorized")) {
            return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_AUTH_FAILED",
                    "本地或上游模型鉴权失败，请检查模型 API 密钥配置。", false, cause);
        }
        return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_UNAVAILABLE",
                "模型服务暂不可用，请检查模型配置后重试。", true, cause);
    }

    private static boolean hasCauseKeyword(Throwable cause, String... keywords) {
        Throwable cursor = cause;
        int depth = 0;
        while (cursor != null && depth++ < 12) {
            String msg = cursor.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(java.util.Locale.ROOT);
                for (String keyword : keywords) {
                    if (lower.contains(keyword)) {
                        return true;
                    }
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }
    public static AiFailure modelEmpty() {
        return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_EMPTY",
                "模型服务返回了空答案，请稍后重试。", true);
    }
    public static AiFailure knowledge(Throwable cause) {
        return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "KNOWLEDGE_UNAVAILABLE",
                "知识检索服务暂不可用，请稍后重试。", true, cause);
    }
    public static AiFailure comparisonTimeout() {
        return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "COMPARISON_TIMEOUT",
                "模式对比已达到总时间上限，未完成的结果已取消。", true);
    }
    public static AiFailure ablationLimit() {
        return new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "ABLATION_UNSUPPORTED",
                "未截断的知识结果超过安全限制，当前请求不支持排序消融；未生成或截断实验依据。", true);
    }
    public static AiFailure interactiveMode() {
        return new AiFailure(HttpStatus.BAD_REQUEST, "EXPERIMENT_ONLY_MODE",
                "消融模式仅支持 compare 的 includeAblations=true。", true);
    }
}
