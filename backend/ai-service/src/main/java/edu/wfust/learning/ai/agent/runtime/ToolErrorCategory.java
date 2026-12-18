package edu.wfust.learning.ai.agent.runtime;

/**
 * 工具错误三分法枚举：瞬时故障 / 参数语义验证错 / 越权或不可恢复故障。
 */
public enum ToolErrorCategory {
    TRANSIENT,
    VALIDATION,
    PERMISSION_OR_FATAL
}
