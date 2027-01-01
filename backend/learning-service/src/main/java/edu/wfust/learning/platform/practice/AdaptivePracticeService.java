package edu.wfust.learning.platform.practice;

import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.AdaptivePracticeMapper;
import edu.wfust.learning.platform.questionbank.QuestionItemCalibrationService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 EduCAT（IEEE TPAMI 2024）框架的启发式 2PL-IRT 自适应专项练习选题服务。
 * <p>
 * 结合：① 2PL-IRT Fisher 最大信息量与 ZPD 黄金正确率窗（P(θ) ∈ [0.55, 0.78]）；
 * ② 先修阻塞主动降权（优先推荐前置已解锁题目）；
 * ③ 贪心知识点曝光控制重排（避免整套题单被单一知识点挤占）。
 */
@Service
public class AdaptivePracticeService {
    private static final double IRT_DISCRIMINATION = 1.15;
    private static final double ZPD_TARGET_PROB = 0.66;
    private static final double EXPOSURE_PENALTY_PER_ITEM = 14.0;
    private static final double PREREQ_BLOCK_PENALTY = 18.0;

    private final AdaptivePracticeMapper mapper;
    private final ObjectMapper json;
    private final Clock clock;
    private final QuestionItemCalibrationService calibrationService;
    private final MasteryRetentionPolicy retentionPolicy = new MasteryRetentionPolicy();

    public AdaptivePracticeService(AdaptivePracticeMapper mapper, ObjectMapper json) {
        this(mapper, json, MasteryRetentionPolicy.DEFAULT_CLOCK, null);
    }

    AdaptivePracticeService(AdaptivePracticeMapper mapper, ObjectMapper json, Clock clock) {
        this(mapper, json, clock, null);
    }

    AdaptivePracticeService(
            AdaptivePracticeMapper mapper,
            ObjectMapper json,
            Clock clock,
            QuestionItemCalibrationService calibrationService
    ) {
        this.mapper = mapper;
        this.json = json;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
        this.calibrationService = calibrationService;
    }

    @Autowired
    public AdaptivePracticeService(
            AdaptivePracticeMapper mapper,
            ObjectMapper json,
            ObjectProvider<Clock> clockProvider,
            ObjectProvider<QuestionItemCalibrationService> calibrationProvider
    ) {
        this(
                mapper,
                json,
                clockProvider == null ? null : clockProvider.getIfAvailable(),
                calibrationProvider == null ? null : calibrationProvider.getIfAvailable()
        );
    }

    public List<Item> recommend(long userId, Long courseId, int limit) {
        if (limit < 1 || limit > 30) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "专项练习数量必须在1到30之间");
        var rows = mapper.candidates(userId, courseId, Math.min(100, limit * 3));
        Map<Long, Double> unlockMastery = new HashMap<>();
        Map<Long, Double> effectiveMasteryByPoint = new HashMap<>();
        List<AdaptivePracticeMapper.UserMasteryRow> allMastery = mapper.allUserMastery(userId);
        if (allMastery != null) {
            for (var m : allMastery) {
                if (m != null && m.knowledgePointId() != null) {
                    var snap = retentionPolicy.evaluate(m.masteryScore(), m.peakMastery(), m.lastStudiedAt(), clock);
                    unlockMastery.put(m.knowledgePointId(), Math.max(snap.peakMastery(), snap.effectiveMastery()));
                    effectiveMasteryByPoint.put(m.knowledgePointId(), snap.effectiveMastery());
                }
            }
        }
        for (var row : rows) {
            Long kpId = row.getKnowledgePointId();
            if (kpId != null && !effectiveMasteryByPoint.containsKey(kpId)) {
                var snap = retentionPolicy.evaluate(row.getMastery(), row.getPeakMastery(), row.getLastStudiedAt(), clock);
                effectiveMasteryByPoint.put(kpId, snap.effectiveMastery());
                unlockMastery.putIfAbsent(kpId, Math.max(snap.peakMastery(), snap.effectiveMastery()));
            }
        }

        Map<Long, QuestionItemCalibrationService.ItemParams> calibrationMap = Map.of();
        if (calibrationService != null) {
            try {
                Map<Long, QuestionItemCalibrationService.ItemParams> loaded = calibrationService.loadCalibrationMap(courseId);
                if (loaded != null) {
                    calibrationMap = loaded;
                }
            } catch (RuntimeException ignored) {
                calibrationMap = Map.of();
            }
        }

        List<ScoredCandidate> pool = new ArrayList<>();
        for (var row : rows) {
            double effectiveMastery = row.getKnowledgePointId() != null && effectiveMasteryByPoint.containsKey(row.getKnowledgePointId())
                    ? effectiveMasteryByPoint.get(row.getKnowledgePointId())
                    : (row.getMastery() == null ? 0.0 : row.getMastery());
            var calibrated = row.getQuestionId() == null ? null : calibrationMap.get(row.getQuestionId());
            int rawDifficulty = calibrated != null
                    ? Math.max(1, Math.min(5, calibrated.calibratedDifficulty()))
                    : (row.getDifficulty() == null ? 3 : Math.max(1, Math.min(5, row.getDifficulty())));
            double discrimination = calibrated != null ? calibrated.estimatedDiscrimination() : IRT_DISCRIMINATION;
            int wrongCount = row.getWrongCount() == null ? 0 : row.getWrongCount();
            boolean isDue = Boolean.TRUE.equals(row.getDue());

            // 启发式 2PL-IRT：优先采用题库实证标定参数 (a, b)，无足量样本时回退默认先验
            double theta = (effectiveMastery - 50.0) / 20.0;
            double b = (rawDifficulty - 3.0) * 0.85;
            double predictedCorrect = 1.0 / (1.0 + Math.exp(-discrimination * (theta - b)));
            double fisherInfo = discrimination * discrimination * predictedCorrect * (1.0 - predictedCorrect);
            // ZPD 黄金正确率窗适配分：在 P(θ) ≈ 0.66（[0.55, 0.78]）取得最高分
            double zpdFit = Math.max(0.0, 1.0 - Math.abs(predictedCorrect - ZPD_TARGET_PROB) / 0.55);

            List<Long> prerequisites = readPrerequisites(row.getPrerequisitesJson());
            boolean blockedByPrereq = prerequisites.stream()
                    .anyMatch(id -> unlockMastery.getOrDefault(id, 0.0) < MasteryRetentionPolicy.MASTERED_THRESHOLD);

            double baseScore = (100.0 - effectiveMastery) * 0.42
                    + wrongCount * 12.0
                    + (isDue ? 28.0 : 0.0)
                    + fisherInfo * 22.0
                    + zpdFit * 16.0
                    - (blockedByPrereq ? PREREQ_BLOCK_PENALTY : 0.0);

            String selectionTag = isDue ? "到期复习"
                    : wrongCount > 0 ? "错题巩固"
                    : blockedByPrereq ? "先修未稳"
                    : (predictedCorrect >= 0.52 && predictedCorrect <= 0.80) ? "难度契合"
                    : effectiveMastery < 60 ? "薄弱突破"
                    : "能力提升";

            String reason = isDue ? "该题关联错题已到复习时间"
                    : wrongCount > 0 ? "该题关联错题累计答错 " + wrongCount + " 次"
                    : effectiveMastery < 60 ? "关联知识点掌握度为 " + Math.round(effectiveMastery) + "%"
                    : "该知识点暂缺少稳定答题记录";
            reason += "；IRT 预计答对率 " + Math.round(predictedCorrect * 100) + "%";
            if (blockedByPrereq) reason += "；先修知识点尚未完全掌握（已适当降权）";

            pool.add(new ScoredCandidate(
                    row,
                    effectiveMastery,
                    wrongCount,
                    isDue,
                    baseScore,
                    round2(predictedCorrect),
                    round2(fisherInfo),
                    selectionTag,
                    blockedByPrereq,
                    reason
            ));
        }

        // 贪心多样性重排（内容均衡与曝光控制）：同知识点连续入选递增惩罚，兼顾多概念覆盖
        List<Item> selected = new ArrayList<>();
        Map<Long, Integer> kpExposure = new HashMap<>();
        while (selected.size() < limit && !pool.isEmpty()) {
            int bestIdx = 0;
            double bestAdjusted = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < pool.size(); i++) {
                ScoredCandidate cand = pool.get(i);
                Long kpId = cand.row.getKnowledgePointId();
                int seen = kpId == null ? 0 : kpExposure.getOrDefault(kpId, 0);
                double adjusted = cand.baseScore - seen * EXPOSURE_PENALTY_PER_ITEM;
                if (adjusted > bestAdjusted + 1e-9) {
                    bestAdjusted = adjusted;
                    bestIdx = i;
                } else if (Math.abs(adjusted - bestAdjusted) <= 1e-9) {
                    Long curId = cand.row.getQuestionId() == null ? Long.MAX_VALUE : cand.row.getQuestionId();
                    Long bestId = pool.get(bestIdx).row.getQuestionId() == null ? Long.MAX_VALUE : pool.get(bestIdx).row.getQuestionId();
                    if (curId < bestId) {
                        bestIdx = i;
                    }
                }
            }
            ScoredCandidate chosen = pool.remove(bestIdx);
            Long kpId = chosen.row.getKnowledgePointId();
            if (kpId != null) {
                kpExposure.merge(kpId, 1, Integer::sum);
            }
            selected.add(new Item(
                    chosen.row.getQuestionId(),
                    chosen.row.getStem(),
                    chosen.row.getKnowledgePointId(),
                    chosen.row.getKnowledgePointName(),
                    chosen.row.getDifficulty(),
                    chosen.effectiveMastery,
                    chosen.wrongCount,
                    chosen.due,
                    round2(Math.max(0.0, bestAdjusted)),
                    chosen.reason,
                    chosen.predictedCorrectRate,
                    chosen.fisherInfo,
                    chosen.selectionTag,
                    chosen.blockedByPrerequisite
            ));
        }
        return selected;
    }

    private List<Long> readPrerequisites(String value) {
        if (value == null || value.isBlank()) return List.of();
        try {
            return json.readValue(value, new TypeReference<>() { });
        } catch (Exception e) {
            return List.of();
        }
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record ScoredCandidate(
            AdaptivePracticeMapper.Candidate row,
            double effectiveMastery,
            int wrongCount,
            boolean due,
            double baseScore,
            double predictedCorrectRate,
            double fisherInfo,
            String selectionTag,
            boolean blockedByPrerequisite,
            String reason
    ) { }

    public record Item(
            Long questionId,
            String stem,
            Long knowledgePointId,
            String knowledgePointName,
            Integer difficulty,
            Double mastery,
            Integer wrongCount,
            boolean due,
            double score,
            String reason,
            Double predictedCorrectRate,
            Double fisherInfo,
            String selectionTag,
            boolean blockedByPrerequisite
    ) {
        public Item(Long questionId, String stem, Long knowledgePointId, String knowledgePointName,
                    Integer difficulty, Double mastery, Integer wrongCount, boolean due, double score, String reason) {
            this(questionId, stem, knowledgePointId, knowledgePointName, difficulty, mastery,
                    wrongCount, due, score, reason, null, null, null, false);
        }
    }
}
