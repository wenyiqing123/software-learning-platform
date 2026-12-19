package edu.wfust.learning.platform.studyplan;

import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 覆盖每日学习计划先修就绪优先排序、V17 峰值解锁判定及推荐采纳任务刷新保留。
 */
class StudyPlanPrereqPriorityTest {
    private final StudyPlanMapper plans = mock(StudyPlanMapper.class);
    private final SpacedReviewMapper reviews = mock(SpacedReviewMapper.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-19T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private final StudyPlanService service = new StudyPlanService(plans, reviews, clock);

    @Test
    void ranksPrereqReadyPracticeBeforeBlockedLowerMasteryCandidate() {
        var date = clock.instant().atZone(clock.getZone()).toLocalDate();
        var now = LocalDateTime.now(clock);
        List<StudyPlanMapper.TaskRow> inserted = new ArrayList<>();

        when(plans.findPlan(eq(7L), any())).thenReturn(new StudyPlanMapper.PlanRow(11L, 7L, date, 20));
        when(plans.tasks(7L, 11L)).thenReturn(List.of()).thenAnswer(inv -> inserted.stream()
                .map(t -> new StudyPlanMapper.TaskRow((long) inserted.indexOf(t) + 1, t.planId(), t.userId(),
                        t.type(), t.targetId(), t.title(), t.detail(), t.minutes(), t.reason(),
                        t.state(), t.sortOrder(), t.courseId()))
                .toList());
        when(plans.completedMinutes(7L, 11L)).thenReturn(0);
        when(plans.reviewCandidates(eq(7L), any())).thenReturn(List.of());
        when(plans.readingCandidates(7L)).thenReturn(List.of());

        var blocked = new StudyPlanMapper.PracticeCandidate();
        blocked.setTargetId(10L);
        blocked.setCourseId(1L);
        blocked.setKnowledgePointId(102L);
        blocked.setTitle("被前置阻断题");
        blocked.setDetail("数据流图");
        blocked.setMastery(15.0);
        blocked.setPeakMastery(15.0);
        blocked.setLastStudiedAt(now);
        blocked.setPrerequisitesJson("[101]");

        var ready = new StudyPlanMapper.PracticeCandidate();
        ready.setTargetId(20L);
        ready.setCourseId(1L);
        ready.setKnowledgePointId(103L);
        ready.setTitle("先修已就绪题");
        ready.setDetail("用例图");
        ready.setMastery(45.0);
        ready.setPeakMastery(45.0);
        ready.setLastStudiedAt(now);
        ready.setPrerequisitesJson("[100]");

        // 仅 100 达到 V17 解锁阈值（>= 60），101 未达标
        when(plans.unlockedKnowledgePointIds(7L)).thenReturn(List.of(100L));
        when(plans.practiceCandidates(7L)).thenReturn(List.of(blocked, ready));
        when(plans.insertTask(any())).thenAnswer(inv -> {
            inserted.add(inv.getArgument(0));
            return 1;
        });

        var plan = service.generate(7L, 20);
        assertThat(plan.tasks()).hasSize(2);
        assertThat(plan.tasks().get(0).targetId()).isEqualTo(20L);
        assertThat(plan.tasks().get(0).reason()).contains("先修已就绪").contains("45%");
        assertThat(plan.tasks().get(1).targetId()).isEqualTo(10L);
        assertThat(plan.tasks().get(1).reason()).contains("存在未达标先修");
    }

    @Test
    void parsesPrerequisiteJsonSafelyAndPreservesAdoptedRecommendationReasonPrefix() {
        assertThat(StudyPlanService.parsePrerequisiteIds(null)).isEmpty();
        assertThat(StudyPlanService.parsePrerequisiteIds("[]")).isEmpty();
        assertThat(StudyPlanService.parsePrerequisiteIds("[1, 2, 3]")).containsExactly(1L, 2L, 3L);
        assertThat(StudyPlanService.parsePrerequisiteIds("bad-json")).isEmpty();

        var date = clock.instant().atZone(clock.getZone()).toLocalDate();
        var plan = new StudyPlanMapper.PlanRow(11L, 7L, date, 30);
        when(plans.findPlan(7L, date)).thenReturn(plan);

        var reading = new StudyPlanMapper.ReadingCandidate();
        reading.setTargetId(301L);
        reading.setTitle("需求分析精读");
        reading.setDetail("软件工程 · 第一章");
        reading.setCourseId(1L);
        when(plans.findReadingTarget(301L)).thenReturn(reading);

        var captured = new ArrayList<StudyPlanMapper.TaskRow>();
        when(plans.insertTask(any())).thenAnswer(inv -> {
            captured.add(inv.getArgument(0));
            return 1;
        });
        when(plans.findTaskByTypeAndTarget(7L, 11L, "READING", 301L))
                .thenReturn(null)
                .thenAnswer(inv -> captured.getFirst());
        when(plans.tasks(7L, 11L)).thenReturn(List.of());

        var result = service.addCustomItem(7L,
                new StudyPlanService.AddItemRequest("READING", 301L, 101L, 15, "[推荐采纳·必修筑基] 先读前置小节"));
        assertThat(result.task().reason()).startsWith(StudyPlanService.CUSTOM_REASON_PREFIX)
                .contains("[推荐采纳·必修筑基]");
    }
}
