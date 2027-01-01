package edu.wfust.learning.platform.recommendation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 基于 TransKT（IJCAI 2025, arXiv:2505.13489）跨课程概念迁移思想的轻量只读先验提示器：
 * <p>
 * 当目标知识点尚无作答记录或有效掌握度偏低（冷启动场景）时，从学生<b>其他课程</b>已稳固掌握
 * （保持度 >= 60%）的知识点中检索共享实体词元/核心概念锚点，输出可解释的迁移先验估计与提示，
 * <b>绝不改写本课正式掌握度分数</b>，也不作为正式考核替代。
 */
public final class CrossCourseTransferAnalyzer {
    private static final double MIN_SOURCE_MASTERY = 60.0;
    private static final double TARGET_COLD_START_CEILING = 60.0;
    private static final Pattern SPLIT_PATTERN = Pattern.compile("[\\s,，、/（）()\\-_:：]+");
    private static final Set<String> STOP_TERMS = Set.of(
            "基础", "原理", "概念", "概述", "介绍", "设计", "分析", "方法", "系统", "技术", "课程", "模型", "管理", "开发"
    );

    private CrossCourseTransferAnalyzer() {
    }

    public static TransferPrior analyze(
            ConceptProfile target,
            List<ConceptProfile> studentConcepts,
            Map<Long, Double> effectiveMasteryByPoint
    ) {
        if (target == null || studentConcepts == null || studentConcepts.isEmpty() || effectiveMasteryByPoint == null) {
            return null;
        }
        double targetMastery = effectiveMasteryByPoint.getOrDefault(target.knowledgePointId(), 0.0);
        if (targetMastery >= TARGET_COLD_START_CEILING) {
            return null;
        }
        Set<String> targetTokens = tokenize(target.name(), target.graphEntity());
        if (targetTokens.isEmpty()) {
            return null;
        }

        ConceptProfile bestSource = null;
        double bestOverlap = 0.0;
        double bestSourceMastery = 0.0;
        List<String> bestSharedTerms = List.of();

        for (ConceptProfile source : studentConcepts) {
            if (source == null || source.knowledgePointId() == null) continue;
            if (source.knowledgePointId().equals(target.knowledgePointId())) continue;
            if (target.courseId() != null && target.courseId().equals(source.courseId())) continue;

            double srcMastery = effectiveMasteryByPoint.getOrDefault(source.knowledgePointId(), 0.0);
            if (srcMastery < MIN_SOURCE_MASTERY) continue;

            Set<String> srcTokens = tokenize(source.name(), source.graphEntity());
            List<String> shared = new ArrayList<>();
            for (String token : targetTokens) {
                if (srcTokens.contains(token) || (token.length() >= 2 && containsPartial(srcTokens, token))) {
                    shared.add(token);
                }
            }
            if (shared.isEmpty()) continue;

            double unionSize = Math.max(1, targetTokens.size() + srcTokens.size() - shared.size());
            double jaccard = shared.size() / unionSize;
            double weightedScore = jaccard * (srcMastery / 100.0);
            if (weightedScore > bestOverlap) {
                bestOverlap = weightedScore;
                bestSource = source;
                bestSourceMastery = srcMastery;
                bestSharedTerms = List.copyOf(shared);
            }
        }

        if (bestSource == null || bestOverlap < 0.14) {
            return null;
        }
        int priorEstimate = (int) Math.round(Math.min(75.0, Math.max(35.0, bestSourceMastery * Math.min(0.85, 0.50 + bestOverlap))));
        String summary = "已跨课程掌握「" + bestSource.name() + "」（" + Math.round(bestSourceMastery)
                + "%），可迁移至本概念（先验参考约 " + priorEstimate + "%，不替代本课测验）";
        return new TransferPrior(
                bestSource.knowledgePointId(),
                bestSource.name(),
                bestSource.courseId(),
                Math.round(bestSourceMastery * 10.0) / 10.0,
                priorEstimate,
                bestSharedTerms,
                summary
        );
    }

    private static boolean containsPartial(Set<String> srcTokens, String targetToken) {
        for (String st : srcTokens) {
            if (st.length() >= 2 && (st.contains(targetToken) || targetToken.contains(st))) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> tokenize(String name, String graphEntity) {
        Set<String> tokens = new LinkedHashSet<>();
        addTokens(tokens, name);
        addTokens(tokens, graphEntity);
        return tokens;
    }

    private static void addTokens(Set<String> out, String raw) {
        if (raw == null || raw.isBlank()) return;
        String cleaned = raw.trim().toLowerCase(Locale.ROOT);
        for (String part : SPLIT_PATTERN.split(cleaned)) {
            if (part.length() < 2 || STOP_TERMS.contains(part)) continue;
            out.add(part);
            // 为较长中文短语提取 2-gram 提升“事务管理 / 数据库事务”等跨课映射召回
            if (part.length() >= 4 && containsCjk(part)) {
                for (int i = 0; i <= part.length() - 2; i++) {
                    String bi = part.substring(i, i + 2);
                    if (!STOP_TERMS.contains(bi)) {
                        out.add(bi);
                    }
                }
            }
        }
    }

    private static boolean containsCjk(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.UnicodeScript.of(s.charAt(i)) == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    public record ConceptProfile(Long knowledgePointId, Long courseId, String name, String graphEntity) { }

    public record TransferPrior(
            Long sourceKnowledgePointId,
            String sourceKnowledgePointName,
            Long sourceCourseId,
            double sourceEffectiveMastery,
            int estimatedPriorPercent,
            List<String> sharedTerms,
            String notice
    ) { }
}
