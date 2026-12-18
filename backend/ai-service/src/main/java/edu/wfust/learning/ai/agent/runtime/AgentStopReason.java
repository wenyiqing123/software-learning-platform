package edu.wfust.learning.ai.agent.runtime;

/**
 * 显式 Agent Loop 三类停止条件细粒度原因枚举。
 */
public enum AgentStopReason {
    FINAL_ANSWER(AgentStopCategory.NORMAL_CONVERGED, "正常收敛终答", false),
    PLAN_COMPLETED(AgentStopCategory.NORMAL_CONVERGED, "多步学习规划全部完成", false),
    MAX_STEPS_EXCEEDED(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT, "达到最大推理步数上限", true),
    TIME_BUDGET_EXCEEDED(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT, "达到单轮墙钟时间预算", true),
    TOKEN_BUDGET_EXCEEDED(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT, "达到单轮估算 Token 预算", true),
    TOOL_CIRCUIT_OPEN(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT, "工具连续异常触发熔断保护", true),
    LOOP_DETECTED(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT, "检测到重复工具调用死循环", true),
    HITL_CONFIRMATION_REQUIRED(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT, "等待学生人工确认审批", true),
    USER_STEER_ABORT(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT, "学生中途主动暂停并保存快照", true),
    CLIENT_DISCONNECTED(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT, "客户端断连取消执行", true),
    KNOWLEDGE_UNAVAILABLE(AgentStopCategory.SYSTEM_ERROR, "知识图谱检索服务暂不可用", true),
    UNRECOVERABLE_ERROR(AgentStopCategory.SYSTEM_ERROR, "运行期不可恢复错误", true);

    private final AgentStopCategory category;
    private final String label;
    private final boolean defaultResumable;

    AgentStopReason(AgentStopCategory category, String label, boolean defaultResumable) {
        this.category = category;
        this.label = label;
        this.defaultResumable = defaultResumable;
    }

    public AgentStopCategory category() {
        return category;
    }

    public String label() {
        return label;
    }

    public boolean isDefaultResumable() {
        return defaultResumable;
    }
}
