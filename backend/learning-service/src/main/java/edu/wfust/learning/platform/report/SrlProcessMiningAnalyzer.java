package edu.wfust.learning.platform.report;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 Fan & Gašević (BJET 2025) 的一阶马尔可夫自调节学习（SRL）过程挖掘只读计算引擎。
 * 对齐 6 个标准 SRL 过程阶段，支持 90 秒时间窗同阶段动作折叠（Episode Folding）、
 * 一阶状态转移概率矩阵计算、元认知卸载循环识别与匿名班级汇总统计。
 */
public final class SrlProcessMiningAnalyzer {
    public static final long EPISODE_FOLDING_WINDOW_SECONDS = 90L;

    private SrlProcessMiningAnalyzer() {
    }

    public enum SrlStage {
        PLANNING("PLANNING", "规划定标", "MC.P"),
        READING("READING", "教材研读", "LC.FR"),
        AI_SCAFFOLD("AI_SCAFFOLD", "助教互动", "AI.S"),
        MONITORING("MONITORING", "练习监控", "MC.M"),
        EVALUATION("EVALUATION", "消错评估", "MC.E"),
        ELABORATION("ELABORATION", "精加工", "HC.EO");

        private final String code;
        private final String label;
        private final String shortCode;

        SrlStage(String code, String label, String shortCode) {
            this.code = code;
            this.label = label;
            this.shortCode = shortCode;
        }

        public String code() {
            return code;
        }

        public String label() {
            return label;
        }

        public String shortCode() {
            return shortCode;
        }

        public static SrlStage fromCode(String raw) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            for (SrlStage stage : values()) {
                if (stage.code.equalsIgnoreCase(raw.trim())) {
                    return stage;
                }
            }
            return null;
        }
    }

    public record SrlActionEvent(String stageCode, LocalDateTime occurredAt) { }

    public record StageCountView(
            String stageCode,
            String stageLabel,
            String shortCode,
            int count,
            double sharePercent
    ) { }

    public record TransitionEdgeView(
            String fromCode,
            String fromLabel,
            String toCode,
            String toLabel,
            int count,
            double probability,
            boolean isOffloadingLoop
    ) { }

    public record SrlProcessModelView(
            int totalActions,
            int episodeCount,
            String patternCode,
            String patternLabel,
            double aiOffloadingLoopRatio,
            double deepRegulationRatio,
            String diagnosisSummary,
            String recommendedActionLabel,
            String recommendedRoute,
            List<StageCountView> stageCounts,
            List<TransitionEdgeView> topTransitions
    ) { }

    public record CohortSrlProcessSummary(
            int analyzedLearners,
            int strategicCount,
            int offloadingRiskCount,
            int trialErrorCount,
            int accumulatingCount,
            double meanDeepRegulationRatio,
            double meanAiOffloadingRatio
    ) { }

    private record ValidAction(SrlStage stage, LocalDateTime occurredAt) { }

    private record EdgeKey(SrlStage from, SrlStage to) { }

    public static SrlProcessModelView analyze(List<SrlActionEvent> rawEvents) {
        List<ValidAction> sorted = new ArrayList<>();
        if (rawEvents != null) {
            for (SrlActionEvent ev : rawEvents) {
                if (ev == null || ev.occurredAt() == null) {
                    continue;
                }
                SrlStage stage = SrlStage.fromCode(ev.stageCode());
                if (stage != null) {
                    sorted.add(new ValidAction(stage, ev.occurredAt()));
                }
            }
        }
        sorted.sort(Comparator.comparing(ValidAction::occurredAt)
                .thenComparingInt(a -> a.stage().ordinal()));

        int totalActions = sorted.size();

        // 时间窗归并（Episode Folding）：相邻同阶段且间隔 <= 90 秒折叠为 1 个连续学习片段
        List<SrlStage> episodes = new ArrayList<>();
        SrlStage currentStage = null;
        LocalDateTime lastActionAt = null;
        for (ValidAction action : sorted) {
            if (currentStage != null && currentStage == action.stage()) {
                long gapSeconds = Math.abs(Duration.between(lastActionAt, action.occurredAt()).getSeconds());
                if (gapSeconds <= EPISODE_FOLDING_WINDOW_SECONDS) {
                    lastActionAt = action.occurredAt();
                    continue;
                }
            }
            episodes.add(action.stage());
            currentStage = action.stage();
            lastActionAt = action.occurredAt();
        }

        int episodeCount = episodes.size();
        Map<SrlStage, Integer> stageCounter = new EnumMap<>(SrlStage.class);
        for (SrlStage s : SrlStage.values()) {
            stageCounter.put(s, 0);
        }
        for (SrlStage ep : episodes) {
            stageCounter.put(ep, stageCounter.get(ep) + 1);
        }

        List<StageCountView> stageCounts = new ArrayList<>(SrlStage.values().length);
        for (SrlStage s : SrlStage.values()) {
            int cnt = stageCounter.getOrDefault(s, 0);
            double share = episodeCount == 0 ? 0.0 : round2(cnt * 100.0 / episodeCount);
            stageCounts.add(new StageCountView(s.code(), s.label(), s.shortCode(), cnt, share));
        }

        int totalTransitions = Math.max(0, episodeCount - 1);
        Map<EdgeKey, Integer> edgeCounts = new LinkedHashMap<>();
        Map<SrlStage, Integer> outgoingTotals = new EnumMap<>(SrlStage.class);
        int offloadingEdges = 0;
        int deepEdges = 0;

        for (int i = 0; i < totalTransitions; i++) {
            SrlStage from = episodes.get(i);
            SrlStage to = episodes.get(i + 1);
            EdgeKey key = new EdgeKey(from, to);
            edgeCounts.merge(key, 1, Integer::sum);
            outgoingTotals.merge(from, 1, Integer::sum);
            if (isOffloadingEdge(from, to)) {
                offloadingEdges++;
            }
            if (isDeepRegulationEdge(from, to)) {
                deepEdges++;
            }
        }

        double aiOffloadingLoopRatio = totalTransitions == 0 ? 0.0 : round4((double) offloadingEdges / totalTransitions);
        double deepRegulationRatio = totalTransitions == 0 ? 0.0 : round4((double) deepEdges / totalTransitions);

        List<TransitionEdgeView> allEdges = new ArrayList<>(edgeCounts.size());
        for (Map.Entry<EdgeKey, Integer> entry : edgeCounts.entrySet()) {
            SrlStage from = entry.getKey().from();
            SrlStage to = entry.getKey().to();
            int cnt = entry.getValue();
            int rowOut = outgoingTotals.getOrDefault(from, 0);
            double prob = rowOut == 0 ? 0.0 : round4((double) cnt / rowOut);
            allEdges.add(new TransitionEdgeView(
                    from.code(),
                    from.label(),
                    to.code(),
                    to.label(),
                    cnt,
                    prob,
                    isOffloadingEdge(from, to)
            ));
        }
        // 提取前 6 条跨阶段或高频转移边（优先按频次降序，同频次跨阶段优先，再按概率降序）
        allEdges.sort(Comparator
                .comparingInt(TransitionEdgeView::count).reversed()
                .thenComparingInt((TransitionEdgeView e) -> e.fromCode().equals(e.toCode()) ? 1 : 0)
                .thenComparing(Comparator.comparingDouble(TransitionEdgeView::probability).reversed())
                .thenComparing(TransitionEdgeView::fromCode)
                .thenComparing(TransitionEdgeView::toCode));
        List<TransitionEdgeView> topTransitions = allEdges.size() <= 6
                ? List.copyOf(allEdges)
                : List.copyOf(allEdges.subList(0, 6));

        int monitoringCount = stageCounter.getOrDefault(SrlStage.MONITORING, 0);
        int evaluationCount = stageCounter.getOrDefault(SrlStage.EVALUATION, 0);
        int elaborationCount = stageCounter.getOrDefault(SrlStage.ELABORATION, 0);
        double monitoringRatio = episodeCount == 0 ? 0.0 : (double) monitoringCount / episodeCount;

        String patternCode;
        String patternLabel;
        String diagnosisSummary;
        String recommendedActionLabel;
        String recommendedRoute;

        if (episodeCount < 3) {
            patternCode = "INSUFFICIENT_TRACE";
            patternLabel = "轨迹积累中";
            diagnosisSummary = "当前统计周期内的连续自调节学习片段不足 3 段，暂不做行为序列倾向归类；建议结合今日学习计划与课程章节逐步积累完整闭环轨迹。";
            recommendedActionLabel = "制定今日学习计划";
            recommendedRoute = "/study-plan";
        } else if (aiOffloadingLoopRatio >= 0.45 && deepRegulationRatio < 0.25) {
            patternCode = "METACOGNITIVE_LAZINESS_RISK";
            patternLabel = "存在元认知卸载倾向";
            diagnosisSummary = "观察到近期行为序列在「助教互动 ↔ 练习监控」间高频往返，缺少研读、消错与精加工衔接，提示可能存在直接借助外部支架替代自主建构的倾向。";
            recommendedActionLabel = "前往费曼复述检验理解";
            recommendedRoute = "/tutor?activity=feynman";
        } else if (monitoringRatio >= 0.60 && (evaluationCount + elaborationCount) == 0) {
            patternCode = "TRIAL_AND_ERROR_DRILLING";
            patternLabel = "高频试错刷题倾向";
            diagnosisSummary = "观察到近期学习片段集中于连续练习作答（占比达 60% 以上），尚未衔接错题消错复盘或笔记/费曼精加工环节，建议及时开展针对性归因巩固。";
            recommendedActionLabel = "前往错题本闭环消错";
            recommendedRoute = "/wrong-book";
        } else {
            patternCode = "STRATEGIC_SELF_REGULATION";
            patternLabel = "策略性自调节协同";
            diagnosisSummary = "观察到近期学习轨迹在规划、研读、监控与评估精加工之间形成了较均衡的流转闭环，外部助教支架主要用于辅助深度思考而非替代自主推导。";
            recommendedActionLabel = "继续推进课程研读";
            recommendedRoute = "/courses";
        }

        return new SrlProcessModelView(
                totalActions,
                episodeCount,
                patternCode,
                patternLabel,
                aiOffloadingLoopRatio,
                deepRegulationRatio,
                diagnosisSummary,
                recommendedActionLabel,
                recommendedRoute,
                List.copyOf(stageCounts),
                topTransitions
        );
    }

    public static CohortSrlProcessSummary summarizeCohort(Map<Long, List<SrlActionEvent>> eventsByLearner) {
        if (eventsByLearner == null || eventsByLearner.isEmpty()) {
            return new CohortSrlProcessSummary(0, 0, 0, 0, 0, 0.0, 0.0);
        }
        int analyzed = 0;
        int strategic = 0;
        int offloadingRisk = 0;
        int trialError = 0;
        int accumulating = 0;
        double sumDeep = 0.0;
        double sumOffloading = 0.0;
        int ratioEligibleCount = 0;

        for (List<SrlActionEvent> events : eventsByLearner.values()) {
            if (events == null || events.isEmpty()) {
                continue;
            }
            SrlProcessModelView model = analyze(events);
            if (model.totalActions() == 0) {
                continue;
            }
            analyzed++;
            switch (model.patternCode()) {
                case "STRATEGIC_SELF_REGULATION" -> strategic++;
                case "METACOGNITIVE_LAZINESS_RISK" -> offloadingRisk++;
                case "TRIAL_AND_ERROR_DRILLING" -> trialError++;
                default -> accumulating++;
            }
            if (model.episodeCount() >= 2) {
                sumDeep += model.deepRegulationRatio();
                sumOffloading += model.aiOffloadingLoopRatio();
                ratioEligibleCount++;
            }
        }

        if (analyzed == 0) {
            return new CohortSrlProcessSummary(0, 0, 0, 0, 0, 0.0, 0.0);
        }
        double meanDeep = ratioEligibleCount == 0 ? 0.0 : round4(sumDeep / ratioEligibleCount);
        double meanOffloading = ratioEligibleCount == 0 ? 0.0 : round4(sumOffloading / ratioEligibleCount);
        return new CohortSrlProcessSummary(
                analyzed,
                strategic,
                offloadingRisk,
                trialError,
                accumulating,
                meanDeep,
                meanOffloading
        );
    }

    private static boolean isOffloadingEdge(SrlStage from, SrlStage to) {
        return (from == SrlStage.AI_SCAFFOLD && to == SrlStage.MONITORING)
                || (from == SrlStage.MONITORING && to == SrlStage.AI_SCAFFOLD)
                || (from == SrlStage.AI_SCAFFOLD && to == SrlStage.AI_SCAFFOLD);
    }

    private static boolean isDeepRegulationEdge(SrlStage from, SrlStage to) {
        return (from == SrlStage.PLANNING && to == SrlStage.READING)
                || (from == SrlStage.READING && to == SrlStage.MONITORING)
                || (from == SrlStage.MONITORING && to == SrlStage.EVALUATION)
                || (to == SrlStage.ELABORATION);
    }

    private static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round4(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.round(value * 10_000.0) / 10_000.0;
    }
}
