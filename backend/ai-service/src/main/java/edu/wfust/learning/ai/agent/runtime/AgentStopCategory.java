package edu.wfust.learning.ai.agent.runtime;

/**
 * Agent Loop 停止大类：自然收敛、工程预算/安全保护、外部人工干预与系统异常。
 */
public enum AgentStopCategory {
    NORMAL_CONVERGED("正常收敛"),
    SAFETY_OR_BUDGET_LIMIT("工程安全与预算硬停"),
    EXTERNAL_OR_HUMAN_INTERRUPT("外部与人工干预停止"),
    SYSTEM_ERROR("系统异常降级收敛");

    private final String label;

    AgentStopCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
