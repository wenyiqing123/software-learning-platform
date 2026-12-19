package edu.wfust.learning.ai.agent.scaffold;

/**
 * 借鉴 Liu, Zhang et al. (Computers & Education 2026) 自适应元认知支架（AMS）的递归阶段枚举：
 * Planning（任务拆解） -> Monitoring（过程监控） -> Adjusting（降负荷线索） -> Fading（理解消退）。
 */
public enum MetacognitiveStage {
    NONE("常规答疑"),
    PLANNING("任务拆解 · P"),
    MONITORING("过程监控 · M"),
    ADJUSTING("降负荷线索 · A"),
    FADED("支架消退 · 完整归纳");

    private final String label;

    MetacognitiveStage(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isActiveGuidance() {
        return this == PLANNING || this == MONITORING || this == ADJUSTING;
    }
}
