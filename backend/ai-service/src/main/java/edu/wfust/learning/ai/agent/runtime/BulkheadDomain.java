package edu.wfust.learning.ai.agent.runtime;

/**
 * 四域舱壁资源隔离枚举：确保重型任务与实验流量与日常交互快通道严格隔离。
 */
public enum BulkheadDomain {
    INTERACTIVE_QA("日常助教问答与断点续跑快通道"),
    TOOL_FANOUT("并行子智能体与工具 IO 通道"),
    PPT_PIPELINE("管理端 PPT 智能建课流水线"),
    COMPARE_EXPERIMENT("科研对照与消融实验独立通道");

    private final String displayLabel;

    BulkheadDomain(String displayLabel) {
        this.displayLabel = displayLabel;
    }

    public String displayLabel() {
        return displayLabel;
    }
}
