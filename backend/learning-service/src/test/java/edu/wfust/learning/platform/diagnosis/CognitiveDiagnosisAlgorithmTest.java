package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PlannedPathway;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ProfileResult;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.DifficultyAttemptRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.LatestFeynmanRow;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class CognitiveDiagnosisAlgorithmTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-11-30T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static KnowledgePointEntity point(long id, long chapterId, String name, String prereqsJson, int order) {
        KnowledgePointEntity kp = new KnowledgePointEntity();
        kp.setId(id);
        kp.setCourseId(1L);
        kp.setChapterId(chapterId);
        kp.setName(name);
        kp.setGraphEntity(name);
        kp.setPrerequisitesJson(prereqsJson);
        kp.setSortOrder(order);
        kp.setEnabled(true);
        return kp;
    }

    private static NodeState nodeState(
            long id, long chapterId, String name, List<Long> prereqs, int order,
            double theta, int attempts, long highDiffErr, int feynmanMisc, String urgency
    ) {
        double pct = Math.round(theta * 1000.0) / 10.0;
        return new NodeState(
                id, 1L, chapterId, name, name, order, prereqs,
                theta, pct, pct, null, pct, pct, 0L, urgency,
                attempts, 0, highDiffErr, feynmanMisc,
                theta < 0.60, false, id + 100, name + "小节",
                null, null, 0, false
        );
    }

    @Test
    void computesFusedThetaWithDifficultyWeightRetentionFeynmanAndWrongPenalty() {
        KnowledgePointEntity kp = point(1L, 1L, "需求分析", "[]", 1);

        // 难度 4 题答对 1 次（权重 1.2）、难度 2 题答错 1 次（权重 1.0）：客观加权 = 1.2 / 2.2 = 0.54545...
        List<DifficultyAttemptRow> attempts = List.of(
                new DifficultyAttemptRow(1L, 4, 1L, 1L),
                new DifficultyAttemptRow(1L, 2, 1L, 0L)
        );
        // 距上次练习 0 天（14天保持率因子 rho = 1.0）
        KnowledgeMasteryEntity mastery = new KnowledgeMasteryEntity();
        mastery.setKnowledgePointId(1L);
        mastery.setMasteryScore(BigDecimal.valueOf(50));
        mastery.setPeakMastery(BigDecimal.valueOf(50));
        mastery.setAttemptCount(2);
        mastery.setLastStudiedAt(LocalDateTime.now(FIXED_CLOCK));

        // 费曼主观分：覆盖 3，遗漏 1，误区 0 -> 75.0
        double feynmanScore = CognitiveStateCalculator.computeFeynmanComprehensionScore(3, 1, 0);
        assertThat(feynmanScore).isEqualTo(75.0);

        LatestFeynmanRow feynmanRow = new LatestFeynmanRow(1L, 3, 1, 0, feynmanScore, LocalDateTime.now(FIXED_CLOCK));

        List<NodeState> states = CognitiveStateCalculator.computeStates(
                List.of(kp),
                Map.of(1L, attempts),
                Map.of(1L, mastery),
                Map.of(1L, feynmanRow),
                Map.of(1L, 1), // 1 条未掌握错题 -> 惩罚 0.03
                Map.of(),
                Map.of(),
                Map.of(),
                JSON,
                FIXED_CLOCK
        );

        assertThat(states).hasSize(1);
        NodeState s = states.getFirst();
        // 0.75 * (1.2/2.2) + 0.25 * 0.75 - 0.03 = 0.40909 + 0.1875 - 0.03 = 0.5666
        assertThat(s.theta()).isCloseTo(0.5666, within(0.001));
        assertThat(s.feynmanScorePercent()).isEqualTo(75.0);
        assertThat(s.weak()).isTrue();
    }

    @Test
    void classifiesAllLearnerProfilesDeterministically() {
        // 1. COLD_START
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "需求分析", List.of(), 1, 0.0, 0, 0, 0, "FRESH")
        )).profileType()).isEqualTo("COLD_START");

        // 2. FOUNDATION_WEAK（共享先修节点 1 偏弱，下游 2 和 3 也弱）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "需求分析", List.of(), 1, 0.30, 3, 0, 0, "FRESH"),
                nodeState(2, 1, "数据流图", List.of(1L), 2, 0.40, 3, 0, 0, "FRESH"),
                nodeState(3, 1, "用例图", List.of(1L), 3, 0.45, 3, 0, 0, "FRESH")
        )).profileType()).isEqualTo("FOUNDATION_WEAK");

        // 3. CRITICAL_CHAIN_WEAK（连续 3 跳链 1 -> 2 -> 3 全部弱且非共享多分支）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "分词", List.of(), 1, 0.35, 2, 0, 0, "FRESH"),
                nodeState(2, 1, "命名实体识别", List.of(1L), 2, 0.30, 2, 0, 0, "FRESH"),
                nodeState(3, 1, "依存句法分析", List.of(2L), 3, 0.33, 2, 0, 0, "FRESH")
        )).profileType()).isEqualTo("CRITICAL_CHAIN_WEAK");

        // 4. SINGLE_CONCEPT_FUZZY（整体达标率 >= 65%，仅 1 个枢纽节点 < 0.45）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "注意力机制", List.of(), 1, 0.25, 3, 0, 0, "FRESH"),
                nodeState(2, 1, "Transformer入门", List.of(1L), 2, 0.75, 4, 0, 0, "FRESH"),
                nodeState(3, 1, "需求规格", List.of(), 3, 0.85, 4, 0, 0, "FRESH"),
                nodeState(4, 1, "软件维护", List.of(), 4, 0.88, 4, 0, 0, "FRESH")
        )).profileType()).isEqualTo("SINGLE_CONCEPT_FUZZY");

        // 5. APPLICATION_GAP（直接先修达标，自身在高难度题出错且低于 0.6）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "需求分析", List.of(), 1, 0.78, 4, 0, 0, "FRESH"),
                nodeState(2, 1, "架构迁移实战", List.of(1L), 2, 0.48, 3, 2, 0, "FRESH")
        )).profileType()).isEqualTo("APPLICATION_GAP");

        // 6. IMBALANCED_STUDY（章节间均分极差 >= 0.40）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "章节一A", List.of(), 1, 0.85, 4, 0, 0, "FRESH"),
                nodeState(2, 2, "章节二B", List.of(), 2, 0.30, 3, 0, 0, "FRESH")
        )).profileType()).isEqualTo("IMBALANCED_STUDY");

        // 7. THRESHOLD_CRITICAL（位于 0.55~0.65 或 FADING/DUE）
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "临界知识点", List.of(), 1, 0.58, 5, 0, 0, "FADING"),
                nodeState(2, 1, "已稳固知识点", List.of(), 2, 0.82, 5, 0, 0, "FRESH")
        )).profileType()).isEqualTo("THRESHOLD_CRITICAL");

        // 8. STEADY_MASTERED
        assertThat(LearnerProfileClassifier.classify(List.of(
                nodeState(1, 1, "知识点A", List.of(), 1, 0.85, 5, 0, 0, "FRESH"),
                nodeState(2, 1, "知识点B", List.of(1L), 2, 0.78, 5, 0, 0, "FRESH")
        )).profileType()).isEqualTo("STEADY_MASTERED");
    }

    @Test
    void computesFormula3PriorityPrunesMasteredAncestorsAndHandlesCyclesSafely() {
        // 图结构：1 (已达标 0.85) -> 2 (薄弱 0.30, 被 3 和 4 依赖 outdeg=2) -> 3 (薄弱 0.40), 2 -> 4 (薄弱 0.50)
        List<NodeState> states = List.of(
                nodeState(1, 1, "已稳固基础", List.of(), 1, 0.85, 5, 0, 0, "FRESH"),
                nodeState(2, 1, "核心先修节点", List.of(1L), 2, 0.30, 4, 0, 0, "FRESH"),
                nodeState(3, 1, "下游节点A", List.of(2L), 3, 0.40, 3, 0, 0, "FRESH"),
                nodeState(4, 1, "下游节点B", List.of(2L), 4, 0.50, 3, 0, 0, "FRESH")
        );
        ProfileResult profile = LearnerProfileClassifier.classify(states);
        PlannedPathway pathway = KnowledgePathPlanner.plan(states, profile);

        assertThat(pathway.cycleDetected()).isFalse();
        // 已达标节点 1 应被反向 BFS 裁剪出最简路径
        assertThat(pathway.steps()).extracting(DiagnosisModels.PathNodePlan::knowledgePointId)
                .doesNotContain(1L)
                .first().isEqualTo(2L);

        // 公式(3) 验证节点 2：outdeg=2 (max=2 -> norm=1.0 -> 0.3), gap=0.7 (0.5*0.7=0.35), pre(1) 已达标=1.0 (0.2*1.0=0.2) => 0.85
        var node2Plan = pathway.rankedWeakNodes().stream()
                .filter(p -> p.knowledgePointId().equals(2L))
                .findFirst().orElseThrow();
        assertThat(node2Plan.priorityBreakdown().rawOutdeg()).isEqualTo(2);
        assertThat(node2Plan.priorityBreakdown().outdegContribution()).isCloseTo(0.3, within(0.001));
        assertThat(node2Plan.priorityBreakdown().gapContribution()).isCloseTo(0.35, within(0.001));
        assertThat(node2Plan.priorityBreakdown().prereqReadyContribution()).isCloseTo(0.2, within(0.001));
        assertThat(node2Plan.priorityScore()).isCloseTo(0.85, within(0.001));

        // 异常先修环路防呆验证（1 <-> 2）：绝不死循环且准确标记 cycleDetected
        List<NodeState> cyclicStates = List.of(
                nodeState(1, 1, "环点A", List.of(2L), 1, 0.30, 2, 0, 0, "FRESH"),
                nodeState(2, 1, "环点B", List.of(1L), 2, 0.40, 2, 0, 0, "FRESH")
        );
        PlannedPathway cyclicPlan = KnowledgePathPlanner.plan(cyclicStates, LearnerProfileClassifier.classify(cyclicStates));
        assertThat(cyclicPlan.cycleDetected()).isTrue();
        assertThat(cyclicPlan.steps()).hasSize(2);
    }

    @Test
    void usesLatestAttemptTimestampToPreventStaleDecayDuringOutboxLag() {
        KnowledgePointEntity kp = point(1L, 1L, "需求分析", "[]", 1);
        LocalDateTime now = LocalDateTime.now(FIXED_CLOCK);

        KnowledgeMasteryEntity staleMastery = new KnowledgeMasteryEntity();
        staleMastery.setKnowledgePointId(1L);
        staleMastery.setMasteryScore(BigDecimal.valueOf(80));
        staleMastery.setPeakMastery(BigDecimal.valueOf(80));
        staleMastery.setAttemptCount(4);
        staleMastery.setLastStudiedAt(now.minusDays(20));

        // Outbox 异步消费者尚未更新 last_studied_at，但 quiz_attempt 已落盘刚刚提交的新作答
        List<DifficultyAttemptRow> attempts = List.of(
                new DifficultyAttemptRow(1L, 2, 4L, 4L, now)
        );

        List<NodeState> states = CognitiveStateCalculator.computeStates(
                List.of(kp),
                Map.of(1L, attempts),
                Map.of(1L, staleMastery),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                JSON,
                FIXED_CLOCK
        );

        assertThat(states).singleElement().satisfies(s -> {
            assertThat(s.daysSinceLastPractice()).isZero();
            assertThat(s.reviewUrgency()).isEqualTo("FRESH");
            assertThat(s.theta()).isCloseTo(1.0, within(0.001));
        });
    }
}
