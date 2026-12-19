package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ChapterMasterySummary;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GuidanceResult;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PlannedPathway;
import edu.wfust.learning.platform.entity.CognitiveDiagnosisCycleEntity;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.CourseChapterRow;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.FeynmanDiagnosisRecordMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 覆盖反向 BFS 已达标先修裁剪减负计数与章节掌握度横向汇总排序。
 */
class KnowledgePathPlannerPruningTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-19T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static NodeState node(long id, long chapterId, String name, List<Long> prereqs, double theta) {
        double pct = Math.round(theta * 1000.0) / 10.0;
        return new NodeState(
                id, 1L, chapterId, name, name, (int) id, prereqs,
                theta, pct, pct, null, pct, pct, 0L, "FRESH",
                3, 0, 0L, 0, theta < 0.60, false, null, null, null, null, 0, false
        );
    }

    @Test
    void countsPrunedMasteredPrerequisitesWithoutDuplicatesAndEstimatesSavedMinutes() {
        // 1 和 2 均已达标（>=0.60）；3 和 4 都依赖 1，仅应计入 1 次裁剪；5 薄弱且依赖 2 与 3
        List<NodeState> states = List.of(
                node(1L, 10L, "基础A", List.of(), 0.85),
                node(2L, 10L, "基础B", List.of(), 0.72),
                node(3L, 20L, "薄弱C", List.of(1L), 0.35),
                node(4L, 20L, "薄弱D", List.of(1L, 2L), 0.40),
                node(5L, 20L, "薄弱E", List.of(2L, 3L), 0.45)
        );
        PlannedPathway pathway = KnowledgePathPlanner.plan(states, LearnerProfileClassifier.classify(states));

        assertThat(pathway.prunedMasteredCount()).isEqualTo(2);
        assertThat(pathway.estimatedSavedMinutes()).isEqualTo(30);
        assertThat(pathway.steps()).extracting(DiagnosisModels.PathNodePlan::knowledgePointId)
                .doesNotContain(1L, 2L);
    }

    @Test
    void returnsZeroPruningForEmptyStates() {
        PlannedPathway pathway = KnowledgePathPlanner.plan(List.of(), null);
        assertThat(pathway.prunedMasteredCount()).isZero();
        assertThat(pathway.estimatedSavedMinutes()).isZero();
    }

    @Test
    void buildsChapterMasterySummariesOrderedBySortOrderWithFallbackNames() {
        CourseMapper courseMapper = mock(CourseMapper.class);
        KnowledgePointMapper pointMapper = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper masteryMapper = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongMapper = mock(WrongQuestionMapper.class);
        CognitiveDiagnosisMapper diagnosisMapper = mock(CognitiveDiagnosisMapper.class);
        FeynmanDiagnosisRecordMapper feynmanMapper = mock(FeynmanDiagnosisRecordMapper.class);
        CognitiveDiagnosisCycleMapper cycleMapper = mock(CognitiveDiagnosisCycleMapper.class);
        AiLearningGuidanceClient guidanceClient = mock(AiLearningGuidanceClient.class);

        CourseEntity course = new CourseEntity();
        course.setId(1L);
        course.setName("软件工程");
        course.setEnabled(true);
        when(courseMapper.selectById(1L)).thenReturn(course);

        KnowledgePointEntity kp1 = new KnowledgePointEntity();
        kp1.setId(1L); kp1.setCourseId(1L); kp1.setChapterId(20L); kp1.setName("设计"); kp1.setGraphEntity("设计"); kp1.setPrerequisitesJson("[]"); kp1.setEnabled(true); kp1.setSortOrder(1);
        KnowledgePointEntity kp2 = new KnowledgePointEntity();
        kp2.setId(2L); kp2.setCourseId(1L); kp2.setChapterId(10L); kp2.setName("需求"); kp2.setGraphEntity("需求"); kp2.setPrerequisitesJson("[]"); kp2.setEnabled(true); kp2.setSortOrder(2);
        KnowledgePointEntity kp3 = new KnowledgePointEntity();
        kp3.setId(3L); kp3.setCourseId(1L); kp3.setChapterId(99L); kp3.setName("测试"); kp3.setGraphEntity("测试"); kp3.setPrerequisitesJson("[]"); kp3.setEnabled(true); kp3.setSortOrder(3);
        when(pointMapper.selectList(any())).thenReturn(List.of(kp1, kp2, kp3));
        when(diagnosisMapper.difficultyAttemptsByUser(7L, 1L)).thenReturn(List.of());
        when(masteryMapper.selectList(any())).thenReturn(List.of());
        when(diagnosisMapper.latestFeynmanByUser(7L, 1L)).thenReturn(List.of());
        when(wrongMapper.countByKnowledgePoint(7L)).thenReturn(List.of());
        when(diagnosisMapper.highDifficultyErrorsByUser(7L, 1L)).thenReturn(List.of());
        when(diagnosisMapper.sectionResourcesByCourse(1L, 7L)).thenReturn(List.of());
        when(diagnosisMapper.flashcardStatesByUser(eq(7L), eq(1L), any())).thenReturn(List.of());
        when(diagnosisMapper.courseChaptersByCourse(1L)).thenReturn(List.of(
                new CourseChapterRow(20L, "系统设计", 2),
                new CourseChapterRow(10L, "需求工程", 1)
        ));
        when(guidanceClient.generate(any(), any(), anyList(), anyList(), anyList()))
                .thenReturn(new GuidanceResult("总览", List.of(), "加油", "RULE_FALLBACK", List.of()));

        CognitiveDiagnosisCycleEntity active = new CognitiveDiagnosisCycleEntity();
        active.setId(55L);
        active.setStatus("ACTIVE");
        active.setCreatedAt(LocalDateTime.now(FIXED_CLOCK));
        when(cycleMapper.selectOne(any())).thenReturn(null);
        when(cycleMapper.insert(any(CognitiveDiagnosisCycleEntity.class))).thenAnswer(inv -> {
            CognitiveDiagnosisCycleEntity e = inv.getArgument(0);
            e.setId(55L);
            return 1;
        });

        var service = new CognitiveDiagnosisService(
                courseMapper, pointMapper, masteryMapper, wrongMapper, diagnosisMapper,
                feynmanMapper, cycleMapper, guidanceClient, mock(StringRedisTemplate.class), JSON, FIXED_CLOCK
        );
        var resp = service.learningPathway(7L, 1L, false, "Bearer tok");
        assertThat(resp.chapterSummaries()).extracting(ChapterMasterySummary::chapterName)
                .containsExactly("需求工程", "系统设计", "第 3 章");
        assertThat(resp.chapterSummaries()).allSatisfy(ch -> {
            assertThat(ch.totalCount()).isEqualTo(1);
            assertThat(ch.masteredCount()).isZero();
        });
    }
}
