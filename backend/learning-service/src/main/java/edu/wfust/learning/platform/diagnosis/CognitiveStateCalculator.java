package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.DifficultyAttemptRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.FlashcardStateRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.LatestFeynmanRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.SectionResourceRow;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 融合难度加权客观表现、14 天半衰期保持率、费曼主观理解与未掌握错题的多源认知状态计算器。
 */
public final class CognitiveStateCalculator {
    public static final double WEAK_THRESHOLD = 0.60;
    public static final double WEAK_THRESHOLD_PERCENT = 60.0;

    private CognitiveStateCalculator() { }

    public static List<NodeState> computeStates(
            List<KnowledgePointEntity> points,
            Map<Long, List<DifficultyAttemptRow>> attemptsByPoint,
            Map<Long, KnowledgeMasteryEntity> masteryByPoint,
            Map<Long, LatestFeynmanRow> feynmanByPoint,
            Map<Long, Integer> unmasteredWrongByPoint,
            Map<Long, Long> highDiffErrorByPoint,
            Map<Long, SectionResourceRow> resourceByPoint,
            Map<Long, FlashcardStateRow> flashcardByPoint,
            ObjectMapper json,
            Clock clock
    ) {
        MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();
        Set<Long> enabledIds = new LinkedHashSet<>();
        for (KnowledgePointEntity kp : points) {
            if (kp.getId() != null) {
                enabledIds.add(kp.getId());
            }
        }

        Map<Long, Integer> sortById = new HashMap<>();
        for (KnowledgePointEntity kp : points) {
            sortById.put(kp.getId(), kp.getSortOrder() == null ? Integer.MAX_VALUE : kp.getSortOrder());
        }

        List<NodeState> result = new ArrayList<>();
        for (KnowledgePointEntity kp : points) {
            Long kpId = kp.getId();
            if (kpId == null) continue;

            List<Long> prerequisites = parsePrerequisites(kpId, kp.getPrerequisitesJson(), enabledIds, sortById, json);
            KnowledgeMasteryEntity mastery = masteryByPoint.get(kpId);
            LatestFeynmanRow feynman = feynmanByPoint.get(kpId);
            List<DifficultyAttemptRow> diffRows = attemptsByPoint.getOrDefault(kpId, List.of());

            int attemptTotal = 0;
            double weightedTotal = 0.0;
            double weightedCorrect = 0.0;
            LocalDateTime latestAttemptAt = null;
            for (DifficultyAttemptRow row : diffRows) {
                long count = row.totalCount() == null ? 0L : row.totalCount();
                long correct = row.correctCount() == null ? 0L : row.correctCount();
                if (row.latestSubmittedAt() != null
                        && (latestAttemptAt == null || row.latestSubmittedAt().isAfter(latestAttemptAt))) {
                    latestAttemptAt = row.latestSubmittedAt();
                }
                if (count <= 0) continue;
                int diff = row.difficulty() == null ? 2 : Math.max(1, Math.min(5, row.difficulty()));
                double weight = 0.8 + 0.1 * diff;
                attemptTotal += (int) count;
                weightedTotal += count * weight;
                weightedCorrect += correct * weight;
            }
            if (attemptTotal == 0 && mastery != null && mastery.getAttemptCount() != null) {
                attemptTotal = mastery.getAttemptCount();
            }

            // 取 knowledge_mastery.last_studied_at 与 quiz_attempt 最新作答时间的最大值，消除 Outbox 异步窗口造成的过时衰减
            LocalDateTime effectiveLastPracticedAt = mastery == null ? null : mastery.getLastStudiedAt();
            if (latestAttemptAt != null
                    && (effectiveLastPracticedAt == null || latestAttemptAt.isAfter(effectiveLastPracticedAt))) {
                effectiveLastPracticedAt = latestAttemptAt;
            }
            MasteryRetentionPolicy.RetentionSnapshot retention = mastery != null
                    ? retentionPolicy.evaluate(
                            mastery.getMasteryScore() == null ? 0.0 : mastery.getMasteryScore().doubleValue(),
                            mastery.getPeakMastery() == null ? null : mastery.getPeakMastery().doubleValue(),
                            effectiveLastPracticedAt,
                            clock)
                    : (latestAttemptAt != null && attemptTotal > 0
                            ? retentionPolicy.evaluate(null, null, latestAttemptAt, clock)
                            : MasteryRetentionPolicy.RetentionSnapshot.EMPTY);

            boolean hasObjective = weightedTotal > 0.0 || (mastery != null && attemptTotal > 0);
            double objectiveBase = weightedTotal > 0.0
                    ? weightedCorrect / weightedTotal
                    : (hasObjective ? retention.currentMastery() / 100.0 : 0.0);

            double retentionFactor = 1.0;
            if (retention.currentMastery() > 0.0) {
                retentionFactor = Math.max(0.0, Math.min(1.0, retention.effectiveMastery() / retention.currentMastery()));
            }
            double objectiveWithRetention = hasObjective
                    ? objectiveBase * (0.35 + 0.65 * retentionFactor)
                    : 0.0;

            Double feynmanScorePercent = feynman != null && feynman.comprehensionScore() != null
                    ? round1(clamp(feynman.comprehensionScore(), 0.0, 100.0))
                    : null;

            double fused;
            if (hasObjective && feynmanScorePercent != null) {
                fused = 0.75 * objectiveWithRetention + 0.25 * (feynmanScorePercent / 100.0);
            } else if (hasObjective) {
                fused = objectiveWithRetention;
            } else if (feynmanScorePercent != null) {
                fused = feynmanScorePercent / 100.0;
            } else {
                fused = 0.0;
            }

            int wrongCount = Math.max(0, unmasteredWrongByPoint.getOrDefault(kpId, 0));
            double errorPenalty = Math.min(0.12, wrongCount * 0.03);
            double theta = (hasObjective || feynmanScorePercent != null)
                    ? round4(clamp(fused - errorPenalty, 0.0, 1.0))
                    : 0.0;
            double thetaPercent = round1(theta * 100.0);

            SectionResourceRow res = resourceByPoint.get(kpId);
            FlashcardStateRow flash = flashcardByPoint.get(kpId);

            boolean isWeak = theta < WEAK_THRESHOLD;
            result.add(new NodeState(
                    kpId,
                    kp.getCourseId(),
                    kp.getChapterId(),
                    kp.getName(),
                    kp.getGraphEntity(),
                    kp.getSortOrder(),
                    prerequisites,
                    theta,
                    thetaPercent,
                    round1(objectiveWithRetention * 100.0),
                    feynmanScorePercent,
                    retention.peakMastery(),
                    retention.effectiveMastery(),
                    retention.daysSinceLastPractice(),
                    retention.reviewUrgency().name(),
                    attemptTotal,
                    wrongCount,
                    highDiffErrorByPoint.getOrDefault(kpId, 0L),
                    feynman != null && feynman.misconceptionCount() != null ? feynman.misconceptionCount() : 0,
                    isWeak,
                    res != null && Boolean.TRUE.equals(res.sectionCompleted()),
                    res != null ? res.sectionId() : null,
                    res != null ? res.sectionTitle() : null,
                    res != null ? res.microLessonId() : null,
                    res != null ? res.microLessonTitle() : null,
                    flash != null && flash.reviewCount() != null ? flash.reviewCount() : 0,
                    flash != null && Boolean.TRUE.equals(flash.due())
            ));
        }
        return result;
    }

    public static double computeFeynmanComprehensionScore(int coveredCount, int missingCount, int misconceptionCount) {
        int covered = Math.max(0, coveredCount);
        int missing = Math.max(0, missingCount);
        int misconceptions = Math.max(0, misconceptionCount);
        int total = Math.max(1, covered + missing);
        double coverage = (covered * 100.0) / total;
        double penalty = Math.min(30.0, misconceptions * 10.0);
        return Math.round(clamp(coverage - penalty, 0.0, 100.0) * 100.0) / 100.0;
    }

    private static List<Long> parsePrerequisites(
            Long selfId,
            String prerequisitesJson,
            Set<Long> enabledIds,
            Map<Long, Integer> sortById,
            ObjectMapper json
    ) {
        if (prerequisitesJson == null || prerequisitesJson.isBlank() || json == null) {
            return List.of();
        }
        try {
            List<Long> parsed = json.readValue(prerequisitesJson, new TypeReference<>() { });
            if (parsed == null) return List.of();
            return parsed.stream()
                    .filter(id -> id != null && !id.equals(selfId) && enabledIds.contains(id))
                    .distinct()
                    .sorted((a, b) -> {
                        int cmp = Integer.compare(sortById.getOrDefault(a, Integer.MAX_VALUE),
                                sortById.getOrDefault(b, Integer.MAX_VALUE));
                        return cmp != 0 ? cmp : Long.compare(a, b);
                    })
                    .toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
