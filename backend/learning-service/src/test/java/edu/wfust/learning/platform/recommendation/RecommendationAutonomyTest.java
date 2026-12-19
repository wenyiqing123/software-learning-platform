package edu.wfust.learning.platform.recommendation;

import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.RecommendationSnapshotMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 覆盖 PAIRS-SRL 确定性三色引导自主权分层、防盲刷路由、先修枢纽出度加权与降级路径。
 */
class RecommendationAutonomyTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-19T08:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private final KnowledgePointMapper points = mock(KnowledgePointMapper.class);
    private final KnowledgeMasteryMapper mastery = mock(KnowledgeMasteryMapper.class);
    private final WrongQuestionMapper wrong = mock(WrongQuestionMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RecommendationSnapshotMapper snapshots = mock(RecommendationSnapshotMapper.class);
    private final CognitiveDiagnosisMapper diagnosis = mock(CognitiveDiagnosisMapper.class);

    private RecommendationService serviceWithDiagnosis() {
        return new RecommendationService(points, mastery, wrong, redis, new ObjectMapper(), snapshots, FIXED_CLOCK, diagnosis);
    }

    private static KnowledgePointEntity point(long id, long courseId, String name, String prereqs, int order) {
        var p = new KnowledgePointEntity();
        p.setId(id);
        p.setCourseId(courseId);
        p.setName(name);
        p.setGraphEntity(name);
        p.setPrerequisitesJson(prereqs);
        p.setSortOrder(order);
        p.setEnabled(true);
        return p;
    }

    private static KnowledgeMasteryEntity mastery(long kpId, double score, double peak, int attempts, int daysAgo) {
        var m = new KnowledgeMasteryEntity();
        m.setKnowledgePointId(kpId);
        m.setMasteryScore(BigDecimal.valueOf(score));
        m.setPeakMastery(BigDecimal.valueOf(peak));
        m.setAttemptCount(attempts);
        m.setLastStudiedAt(LocalDateTime.now(FIXED_CLOCK).minusDays(daysAgo));
        return m;
    }

    @Test
    void redAutonomyRoutesBlockedAndUnreadPointsToReadingOrMicroLesson() {
        var p1 = point(1L, 10L, "需求分析", "[]", 1);
        var p2 = point(2L, 10L, "数据流图", "[1]", 2);
        var p3 = point(3L, 10L, "用例图", "[]", 3);
        when(points.selectList(any())).thenReturn(List.of(p1, p2, p3));
        when(mastery.selectList(any())).thenReturn(List.of(
                mastery(1L, 30.0, 30.0, 2, 1),
                mastery(2L, 20.0, 20.0, 1, 1)
        ));
        when(wrong.countByKnowledgePoint(7L)).thenReturn(List.of());
        when(diagnosis.sectionResourcesByUser(7L)).thenReturn(List.of(
                new CognitiveDiagnosisMapper.SectionResourceRow(1L, 101L, "需求精读", false, 501L, "需求证据微课"),
                new CognitiveDiagnosisMapper.SectionResourceRow(2L, 102L, "DFD 精读", true, null, null),
                new CognitiveDiagnosisMapper.SectionResourceRow(3L, 103L, "用例图精读", false, null, null)
        ));

        var result = serviceWithDiagnosis().forUser(7L);
        var rec2 = result.stream().filter(r -> r.id().equals(2L)).findFirst().orElseThrow();
        var rec3 = result.stream().filter(r -> r.id().equals(3L)).findFirst().orElseThrow();

        // 先修未达标：指向首个未达标先修的证据微课
        assertThat(rec2.autonomyLevel()).isEqualTo("RED");
        assertThat(rec2.autonomyLabel()).isEqualTo("必修筑基");
        assertThat(rec2.srlQuadrant()).isEqualTo("FOUNDATION_NEEDED");
        assertThat(rec2.primaryActionType()).isEqualTo("MICRO_LESSON");
        assertThat(rec2.primaryRoute()).isEqualTo("/micro-lessons?courseId=10&sectionId=101");

        // 零作答且小节未读：防盲刷指向课程阅读
        assertThat(rec3.autonomyLevel()).isEqualTo("RED");
        assertThat(rec3.primaryActionType()).isEqualTo("READING");
        assertThat(rec3.primaryRoute()).isEqualTo("/courses?courseId=10&sectionId=103");
    }

    @Test
    void classifiesYellowReviewPracticeAndGreenMasteredWithHubOutDegreeBoost() {
        var hub = point(1L, 10L, "核心枢纽", "[]", 1);
        var childA = point(2L, 10L, "分支A", "[1]", 2);
        var childB = point(3L, 10L, "分支B", "[1]", 3);
        var green = point(4L, 10L, "已稳固", "[]", 4);
        var dueWithWrong = point(5L, 10L, "到期错题点", "[]", 5);
        when(points.selectList(any())).thenReturn(List.of(hub, childA, childB, green, dueWithWrong));
        when(mastery.selectList(any())).thenReturn(List.of(
                mastery(1L, 82.0, 82.0, 6, 0),
                mastery(2L, 55.0, 55.0, 3, 0),
                mastery(3L, 55.0, 55.0, 3, 0),
                mastery(4L, 85.0, 85.0, 5, 0),
                mastery(5L, 70.0, 70.0, 4, 14)
        ));
        when(wrong.countByKnowledgePoint(7L)).thenReturn(List.of(
                Map.of("knowledgePointId", 5L, "wrongCount", 2L)
        ));
        when(diagnosis.sectionResourcesByUser(7L)).thenReturn(List.of());

        var result = serviceWithDiagnosis().forUser(7L);
        var recHub = result.stream().filter(r -> r.id().equals(1L)).findFirst().orElseThrow();
        var recChildA = result.stream().filter(r -> r.id().equals(2L)).findFirst().orElseThrow();
        var recGreen = result.stream().filter(r -> r.id().equals(4L)).findFirst().orElseThrow();
        var recDue = result.stream().filter(r -> r.id().equals(5L)).findFirst().orElseThrow();

        // 先修已达标的枢纽节点（outDegree=2）分数高于同等掌握度的普通节点（outDegree=0）
        assertThat(recHub.score()).isGreaterThan(recGreen.score());
        assertThat(recGreen.autonomyLevel()).isEqualTo("GREEN");
        assertThat(recGreen.autonomyLabel()).isEqualTo("稳固进阶");
        assertThat(recGreen.srlQuadrant()).isEqualTo("HIGH_FLUENCY");
        assertThat(recGreen.primaryActionType()).isEqualTo("PRACTICE");

        assertThat(recChildA.autonomyLevel()).isEqualTo("YELLOW");
        assertThat(recChildA.autonomyLabel()).isEqualTo("自主调节");
        assertThat(recChildA.primaryActionType()).isEqualTo("PRACTICE");
        assertThat(recChildA.primaryRoute()).isEqualTo("/practice?knowledgePointId=2");

        assertThat(recDue.autonomyLevel()).isEqualTo("YELLOW");
        assertThat(recDue.primaryActionType()).isEqualTo("REVIEW");
        assertThat(recDue.primaryRoute()).isEqualTo("/review");
    }

    @Test
    void degradesGracefullyWithoutDiagnosisMapper() {
        var legacyService = new RecommendationService(points, mastery, wrong, redis, new ObjectMapper(), snapshots, FIXED_CLOCK);
        when(points.selectList(any())).thenReturn(List.of(point(1L, 10L, "需求分析", "[]", 1)));
        when(mastery.selectList(any())).thenReturn(List.of());
        when(wrong.countByKnowledgePoint(7L)).thenReturn(List.of());

        var result = legacyService.forUser(7L);
        assertThat(result).singleElement().satisfies(rec -> {
            assertThat(rec.autonomyLevel()).isEqualTo("YELLOW");
            assertThat(rec.srlQuadrant()).isEqualTo("FOUNDATION_NEEDED");
            assertThat(rec.sectionId()).isNull();
            assertThat(rec.primaryRoute()).isEqualTo("/practice?knowledgePointId=1");
        });
    }

    @Test
    void classifiesLowMasteryHighWrongUnreadSectionAsRedHighFrictionStruggle() {
        var struggling = point(8L, 10L, "数据流图平衡", "[]", 1);
        when(points.selectList(any())).thenReturn(List.of(struggling));
        when(mastery.selectList(any())).thenReturn(List.of(mastery(8L, 28.0, 28.0, 4, 1)));
        when(wrong.countByKnowledgePoint(7L)).thenReturn(List.of(
                Map.of("knowledgePointId", 8L, "wrongCount", 3L)
        ));
        when(diagnosis.sectionResourcesByUser(7L)).thenReturn(List.of(
                new CognitiveDiagnosisMapper.SectionResourceRow(8L, 208L, "DFD 平衡精读", false, null, null)
        ));

        var result = serviceWithDiagnosis().forUser(7L);
        assertThat(result).singleElement().satisfies(rec -> {
            assertThat(rec.autonomyLevel()).isEqualTo("RED");
            assertThat(rec.autonomyLabel()).isEqualTo("必修筑基");
            assertThat(rec.srlQuadrant()).isEqualTo("HIGH_FRICTION_STRUGGLE");
            assertThat(rec.primaryActionType()).isEqualTo("READING");
            assertThat(rec.primaryRoute()).isEqualTo("/courses?courseId=10&sectionId=208");
        });
    }
}
