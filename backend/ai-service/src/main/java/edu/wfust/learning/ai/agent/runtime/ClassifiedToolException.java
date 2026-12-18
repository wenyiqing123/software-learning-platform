package edu.wfust.learning.ai.agent.runtime;

/**
 * 工具三分法结构化异常，用于在受管智能体运行期间向上游重试器传递精确错误类别与纠偏信息。
 */
public class ClassifiedToolException extends RuntimeException {
    private final ToolErrorCategory category;
    private final int httpStatus;
    private final String errorCode;
    private final String guidanceMessage;

    public ClassifiedToolException(
            ToolErrorCategory category,
            int httpStatus,
            String errorCode,
            String guidanceMessage,
            Throwable cause
    ) {
        super(guidanceMessage == null || guidanceMessage.isBlank() ? errorCode : guidanceMessage, cause);
        this.category = category == null ? ToolErrorCategory.PERMISSION_OR_FATAL : category;
        this.httpStatus = httpStatus;
        this.errorCode = errorCode == null ? "TOOL_ERROR" : errorCode;
        this.guidanceMessage = guidanceMessage == null ? "工具调用失败，请根据上下文调整后继续。" : guidanceMessage;
    }

    public ToolErrorCategory category() {
        return category;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String errorCode() {
        return errorCode;
    }

    public String guidanceMessage() {
        return guidanceMessage;
    }
}
