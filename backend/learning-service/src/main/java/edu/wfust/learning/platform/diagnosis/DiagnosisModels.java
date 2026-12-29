package edu.wfust.learning.platform.diagnosis;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 认知诊断与个性化学习路径闭环领域模型与接口契约。
 */
public final class DiagnosisModels {
    private DiagnosisModels() { }

    public enum LearnerProfileType {
        COLD_START("初学启航型", "当前课程尚缺少作答或费曼复述记录，建议先建立前置核心概念基础。"),
        FOUNDATION_WEAK("基础知识薄弱型", "多个薄弱知识点共享同一未达标前置知识，需先补齐共享先修。"),
        CRITICAL_CHAIN_WEAK("关键路径薄弱型", "连续多级先修知识点链条均低于 60% 达标线，建议逐级拓扑夯实。"),
        SINGLE_CONCEPT_FUZZY("单一概念模糊型", "整体课程掌握较好，但个别核心枢纽概念薄弱，若不弥补将影响下游延伸。"),
        APPLICATION_GAP("应用迁移不足型", "前置理论基础已达标，但在中高难度综合题或概念迁徙表达上存在短板。"),
        IMBALANCED_STUDY("偏科发展型", "不同章节间的认知掌握水平差距较大，存在明显偏科现象。"),
        THRESHOLD_CRITICAL("临界达标巩固型", "关键知识点处于 60% 阈值附近或出现记忆保持回落风险，亟需巩固。"),
        STEADY_MASTERED("稳固掌握进阶型", "核心知识点均已稳固达标，可聚焦拓展应用与周期复习保持。");

        private final String label;
        private final String defaultDescription;

        LearnerProfileType(String label, String defaultDescription) {
            this.label = label;
            this.defaultDescription = defaultDescription;
        }

        public String label() { return label; }
        public String defaultDescription() { return defaultDescription; }
    }

    public record NodeState(
            Long knowledgePointId,
            Long courseId,
            Long chapterId,
            String name,
            String graphEntity,
            Integer sortOrder,
            List<Long> prerequisiteIds,
            double theta,
            double thetaPercent,
            double objectiveScorePercent,
            Double feynmanScorePercent,
            double peakMasteryPercent,
            double effectiveMasteryPercent,
            long daysSinceLastPractice,
            String reviewUrgency,
            int attemptCount,
            int unmasteredWrongCount,
            long highDifficultyErrorCount,
            int feynmanMisconceptionCount,
            boolean weak,
            boolean sectionCompleted,
            Long sectionId,
            String sectionTitle,
            Long microLessonId,
            String microLessonTitle,
            int flashcardReviewCount,
            boolean flashcardDue
    ) {
        public boolean unlockReady() {
            return Math.max(peakMasteryPercent, thetaPercent) >= 60.0;
        }
    }

    public record ProfileResult(
            String profileType,
            String profileLabel,
            String reason,
            List<String> evidencePoints
    ) { }

    public record PriorityBreakdown(
            int rawOutdeg,
            double outdegContribution,
            double gapContribution,
            double prereqReadyContribution
    ) { }

    public record PathNodePlan(
            int stepOrder,
            Long knowledgePointId,
            Long courseId,
            String name,
            String graphEntity,
            double thetaPercent,
            double objectiveScorePercent,
            Double feynmanScorePercent,
            String roleCode,
            String roleLabel,
            double priorityScore,
            PriorityBreakdown priorityBreakdown,
            List<String> prerequisiteNames,
            String actionType,
            String actionLabel,
            String recommendedResource,
            String actionRoute,
            int estimatedMinutes,
            String reviewUrgency
    ) { }

    public record ChapterMasterySummary(
            Long chapterId,
            String chapterName,
            int sortOrder,
            int masteredCount,
            int totalCount,
            double averageMasteryPercent
    ) { }

    public record PlannedPathway(
            List<PathNodePlan> steps,
            List<PathNodePlan> rankedWeakNodes,
            boolean cycleDetected,
            int prunedMasteredCount,
            int estimatedSavedMinutes
    ) {
        public PlannedPathway(List<PathNodePlan> steps, List<PathNodePlan> rankedWeakNodes, boolean cycleDetected) {
            this(steps, rankedWeakNodes, cycleDetected, 0, 0);
        }
    }

    public record GuidanceStepAdvice(
            String knowledgePoint,
            String focus,
            String resourceTip
    ) { }

    public record GuidanceResult(
            String overview,
            List<GuidanceStepAdvice> stepAdvice,
            String encouragement,
            String source,
            List<String> evidenceHighlights
    ) { }

    public record InitialNodeSnapshot(
            Long knowledgePointId,
            String knowledgePointName,
            double initialThetaPercent,
            String initialActionType
    ) { }

    public record RediagnosisNodeDelta(
            Long knowledgePointId,
            String knowledgePointName,
            double beforePercent,
            double afterPercent,
            double deltaPercent,
            String outcome,
            String outcomeLabel,
            String adjustedActionLabel,
            String adjustedResource,
            String adjustedRoute,
            String explanation
    ) { }

    public record RediagnosisReport(
            Long cycleId,
            LocalDateTime rediagnosedAt,
            double averageGain,
            int resolvedWeakCount,
            int totalTargetCount,
            String summary,
            List<RediagnosisNodeDelta> nodeDeltas
    ) { }

    public record CycleSummaryView(
            Long cycleId,
            String status,
            double thresholdPercent,
            LocalDateTime createdAt,
            LocalDateTime rediagnosedAt,
            Double averageGain,
            int resolvedWeakCount,
            RediagnosisReport latestRediagnosis
    ) { }

    public record LearningPathwayResponse(
            Long courseId,
            String courseName,
            double thresholdPercent,
            ProfileResult profile,
            List<NodeState> nodeStates,
            List<PathNodePlan> rankedWeakNodes,
            List<PathNodePlan> pathwaySteps,
            boolean cycleDetected,
            GuidanceResult guidance,
            CycleSummaryView activeCycle,
            int prunedMasteredCount,
            int estimatedSavedMinutes,
            List<ChapterMasterySummary> chapterSummaries
    ) {
        public LearningPathwayResponse(
                Long courseId,
                String courseName,
                double thresholdPercent,
                ProfileResult profile,
                List<NodeState> nodeStates,
                List<PathNodePlan> rankedWeakNodes,
                List<PathNodePlan> pathwaySteps,
                boolean cycleDetected,
                GuidanceResult guidance,
                CycleSummaryView activeCycle
        ) {
            this(courseId, courseName, thresholdPercent, profile, nodeStates, rankedWeakNodes,
                    pathwaySteps, cycleDetected, guidance, activeCycle, 0, 0, List.of());
        }
    }

    public record FeynmanRecordRequest(
            @Positive Long knowledgePointId,
            @Size(max = 160) String knowledgePointName,
            @Positive Long courseId,
            @Min(0) int coveredCount,
            @Min(0) int missingCount,
            @Min(0) int misconceptionCount
    ) { }

    public record FeynmanRecordResponse(
            Long id,
            Long knowledgePointId,
            String knowledgePointName,
            double comprehensionScore,
            LocalDateTime createdAt
    ) { }

    public record LearnerScaffoldSignal(
            String profileType,
            String profileLabel,
            String autonomyLevel,
            String focusConceptName,
            Double focusConceptMastery,
            boolean prerequisiteBlocked,
            List<String> recentMisconceptionTags,
            boolean recentHighLoadAlert,
            String recommendedHintIntensity,
            String signalBasis
    ) {
        public LearnerScaffoldSignal {
            recentMisconceptionTags = recentMisconceptionTags == null
                    ? List.of()
                    : List.copyOf(recentMisconceptionTags);
        }
    }

    public record GoalSkillGapRequest(
            @Positive Long courseId,
            @Size(max = 240) String goalText,
            @Size(max = 10) List<@Positive Long> targetKnowledgePointIds,
            @jakarta.validation.constraints.Min(15) @jakarta.validation.constraints.Max(360) Integer budgetMinutes
    ) {
    }

    public record SkillGapStep(
            int stepOrder,
            Long knowledgePointId,
            Long courseId,
            String name,
            String roleCode,
            String roleLabel,
            double thetaPercent,
            int estimatedMinutes,
            String planType,
            String actionLabel,
            String actionRoute,
            String reason,
            boolean withinBudget
    ) {
    }

    public record GoalSkillGapResponse(
            String goalText,
            int budgetMinutes,
            String mappingMode,
            List<String> matchedTargetNames,
            int totalClosureCount,
            int masteredSkipCount,
            int gapSkillCount,
            int plannedMinutes,
            int savedMinutes,
            double goalReadinessPercent,
            List<SkillGapStep> sprintSteps,
            List<SkillGapStep> overflowSteps,
            String summaryNote
    ) {
    }
}
