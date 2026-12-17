package edu.wfust.learning.ai.agent.fanout;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 可解释确定性复合提问分类器：
 * 仅当学生提问同时命中「个人学情维度（掌握度/薄弱点/错题/计划/诊断）」与
 * 「课程图谱结构维度（知识图谱/三元组/先修依赖/概念关系/路径）」时触发并行 Fanout。
 */
@Component
public class ComplexLearningQueryClassifier {
    private static final List<String> LEARNER_SIGNALS = List.of(
            "薄弱", "掌握", "保持度", "遗忘", "错题", "错因", "学习计划", "今日计划",
            "复习", "诊断", "我的进度", "认知画像", "补救", "个人推荐", "学习路径", "先修情况"
    );
    private static final List<String> GRAPH_SIGNALS = List.of(
            "知识图谱", "图谱", "三元组", "先修", "前置", "依赖", "路径",
            "关联", "关系", "联系", "对比", "区别", "体系", "推导", "框架"
    );

    private final AgentScopeProperties properties;

    public ComplexLearningQueryClassifier(AgentScopeProperties properties) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
    }

    public record ClassificationResult(
            boolean parallelFanout,
            List<String> matchedLearnerSignals,
            List<String> matchedGraphSignals,
            String reason
    ) {
    }

    public ClassificationResult classify(AnswerRequest request) {
        if (request == null || !properties.getFanout().isEnabled()) {
            return new ClassificationResult(false, List.of(), List.of(), "并行编排开关未启用");
        }
        if (request.mode() == QaMode.DIRECT || request.hasAttachments()) {
            return new ClassificationResult(false, List.of(), List.of(), "直答或附件提问保持单协调者主链路");
        }
        String q = request.effectiveQuestion();
        if (q == null || q.isBlank()) {
            return new ClassificationResult(false, List.of(), List.of(), "空白提问不触发并行查证");
        }
        String normalized = q.trim();
        List<String> learnerHits = matchLearnerSignals(normalized);
        List<String> graphHits = matchGraphSignals(normalized);
        boolean trigger = !learnerHits.isEmpty() && !graphHits.isEmpty();
        String reason = trigger
                ? "同时命中个人学情(" + String.join("、", learnerHits) + ")与图谱结构(" + String.join("、", graphHits) + ")"
                : "单维提问保持常规协调者按需调用";
        return new ClassificationResult(trigger, learnerHits, graphHits, reason);
    }

    public static List<String> matchLearnerSignals(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        for (String signal : LEARNER_SIGNALS) {
            if (normalizedText.contains(signal)) {
                hits.add(signal);
            }
        }
        return List.copyOf(hits);
    }

    public static List<String> matchGraphSignals(String normalizedText) {
        if (normalizedText == null || normalizedText.isBlank()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        for (String signal : GRAPH_SIGNALS) {
            if (normalizedText.contains(signal)) {
                hits.add(signal);
            }
        }
        return List.copyOf(hits);
    }
}
