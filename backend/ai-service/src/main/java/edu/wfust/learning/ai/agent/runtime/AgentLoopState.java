package edu.wfust.learning.ai.agent.runtime;

import java.util.EnumSet;
import java.util.Set;

/**
 * 显式 Agent Loop 生命周期状态枚举。
 */
public enum AgentLoopState {
    CREATED,
    ROUTING,
    PLANNING,
    REASONING,
    ACTING,
    OBSERVING,
    PAUSED_FOR_HITL,
    PAUSED_FOR_STEER,
    CONVERGED,
    STOPPED_BY_BUDGET,
    STOPPED_BY_ERROR,
    CANCELLED;

    private static final Set<AgentLoopState> TERMINAL_STATES = EnumSet.of(
            CONVERGED,
            STOPPED_BY_BUDGET,
            STOPPED_BY_ERROR,
            CANCELLED
    );

    private static final Set<AgentLoopState> PAUSED_STATES = EnumSet.of(
            PAUSED_FOR_HITL,
            PAUSED_FOR_STEER
    );

    public boolean isTerminal() {
        return TERMINAL_STATES.contains(this);
    }

    public boolean isPaused() {
        return PAUSED_STATES.contains(this);
    }

    /**
     * 除正常自然收敛外，挂起、预算超限、异常中断或客户端取消态在拥有有效快照时均可断点续跑。
     */
    public boolean isResumableState() {
        return this == PAUSED_FOR_HITL
                || this == PAUSED_FOR_STEER
                || this == STOPPED_BY_BUDGET
                || this == STOPPED_BY_ERROR
                || this == CANCELLED;
    }
}
