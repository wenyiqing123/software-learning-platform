package edu.wfust.learning.platform.studyplan;

import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StudyPlanServiceTest {
    private final StudyPlanMapper plans=mock(StudyPlanMapper.class);
    private final SpacedReviewMapper reviews=mock(SpacedReviewMapper.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-19T02:00:00Z"),ZoneId.of("Asia/Shanghai"));
    private final StudyPlanService service=new StudyPlanService(plans,reviews,clock);

    @Test void rejectsBudgetOutsideFiveToTwoHundredFortyMinutes() {
        assertThatThrownBy(()->service.generate(7,4)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(()->service.generate(7,241)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(plans,reviews);
    }

    @Test void generatesDeterministicRealTasksWithinBudget() {
        var date=clock.instant().atZone(clock.getZone()).toLocalDate();
        when(plans.findPlan(eq(7L),any())).thenReturn(new StudyPlanMapper.PlanRow(11L,7L,date,20));
        when(plans.tasks(7L,11L)).thenReturn(List.of()).thenAnswer(invocation->inserted.stream().map(t->new StudyPlanMapper.TaskRow((long)inserted.indexOf(t)+1,11L,7L,t.type(),t.targetId(),t.title(),t.detail(),t.minutes(),t.reason(),t.state(),t.sortOrder(),t.courseId())).toList());
        when(plans.completedMinutes(7L,11L)).thenReturn(0);
        var review=new StudyPlanMapper.ReviewCandidate();review.setTargetId(21L);review.setTitle("复习DFD");review.setDetail("数据流图");review.setCourseId(1L);
        when(plans.reviewCandidates(eq(7L),any())).thenReturn(List.of(review));
        var readingOne=new StudyPlanMapper.ReadingCandidate();readingOne.setTargetId(101L);readingOne.setTitle("阅读需求分析");readingOne.setDetail("软件工程 · 第1章");readingOne.setCourseId(1L);
        var readingTwo=new StudyPlanMapper.ReadingCandidate();readingTwo.setTargetId(102L);readingTwo.setTitle("阅读数据流图");readingTwo.setDetail("软件工程 · 第1章");readingTwo.setCourseId(1L);
        when(plans.readingCandidates(7L)).thenReturn(List.of(readingOne,readingTwo));
        var practice=new StudyPlanMapper.PracticeCandidate();practice.setTargetId(31L);practice.setTitle("练习DFD");practice.setDetail("数据流图");practice.setCourseId(1L);practice.setMastery(0.0);
        when(plans.practiceCandidates(7L)).thenReturn(List.of(practice));
        when(plans.insertTask(any())).thenAnswer(inv->{inserted.add(inv.getArgument(0));return 1;});
        var result=service.generate(7,20);
        assertThat(result.tasks()).extracting(StudyPlanService.PlanTaskView::type).containsExactly("REVIEW","READING");
        assertThat(result.tasks()).extracting(StudyPlanService.PlanTaskView::minutes).containsExactly(5,15);
        assertThat(result.tasks().stream().mapToInt(StudyPlanService.PlanTaskView::minutes).sum()).isLessThanOrEqualTo(result.budgetMinutes());
        assertThat(result.tasks().get(0).path()).isEqualTo("/review?wrongQuestionId=21");
        assertThat(result.tasks().get(1).path()).contains("courseId=1").contains("sectionId=101");
    }
    private final List<StudyPlanMapper.TaskRow> inserted=new ArrayList<>();
    @Test void onlyCompletesPlanTaskAfterLearningEvidenceExists() {
        var date=clock.instant().atZone(clock.getZone()).toLocalDate();
        var plan=new StudyPlanMapper.PlanRow(11L,7L,date,30);
        var pending=new StudyPlanMapper.TaskRow(4L,11L,7L,"PRACTICE",31L,"练习DFD","数据流图",10,"掌握度较低","PENDING",1,1L);
        when(plans.findPlan(7L,date)).thenReturn(plan);
        when(plans.findTask(7L,11L,4L)).thenReturn(pending);
        when(plans.hasCorrectAttempt(eq(7L),eq(31L),any(),any())).thenReturn(0);
        assertThatThrownBy(()->service.updateTask(7,4,"COMPLETE")).isInstanceOf(ResponseStatusException.class);
        verify(plans,never()).updateState(anyLong(),anyLong(),anyLong(),anyString(),any());
        verify(plans).hasCorrectAttempt(eq(7L),eq(31L),any(),any());
    }

    @Test void addsCustomPracticeItemIdempotentlyAndPreservesItAcrossRegenerate() {
        var date = clock.instant().atZone(clock.getZone()).toLocalDate();
        var plan = new StudyPlanMapper.PlanRow(11L, 7L, date, 30);
        when(plans.findPlan(7L, date)).thenReturn(plan);

        var practice = new StudyPlanMapper.PracticeCandidate();
        practice.setTargetId(51L);
        practice.setTitle("等价类划分练习");
        practice.setDetail("黑盒测试");
        practice.setCourseId(3L);
        practice.setMastery(42.0);
        when(plans.findFirstPracticeTargetByKnowledgePoint(9L)).thenReturn(practice);

        var customTask = new StudyPlanMapper.TaskRow(
                88L, 11L, 7L, "PRACTICE", 51L, "等价类划分练习", "黑盒测试", 15,
                StudyPlanService.CUSTOM_REASON_PREFIX + "巩固等价类划分薄弱点", "PENDING", 1, 3L);
        when(plans.findTaskByTypeAndTarget(7L, 11L, "PRACTICE", 51L))
                .thenReturn(null)
                .thenReturn(customTask)
                .thenReturn(customTask);
        when(plans.tasks(7L, 11L))
                .thenReturn(List.of())
                .thenReturn(List.of(customTask))
                .thenReturn(List.of(customTask));

        var first = service.addCustomItem(7L, new StudyPlanService.AddItemRequest("PRACTICE", null, 9L, 15, "巩固等价类划分薄弱点"));
        assertThat(first.alreadyExists()).isFalse();
        assertThat(first.task().id()).isEqualTo(88L);
        assertThat(first.task().reason()).startsWith(StudyPlanService.CUSTOM_REASON_PREFIX);
        verify(plans, times(1)).insertTask(any());

        // 二次追加相同目标直接幂等返回已有任务
        var duplicate = service.addCustomItem(7L, new StudyPlanService.AddItemRequest("PRACTICE", null, 9L, 15, "重复建议"));
        assertThat(duplicate.alreadyExists()).isTrue();
        assertThat(duplicate.task().id()).isEqualTo(88L);
        verify(plans, times(1)).insertTask(any());

        // generate() 刷新今日计划时，自定义待办不占用后重复插入，且预算扣除自定义任务用时
        when(plans.completedMinutes(7L, 11L)).thenReturn(0);
        when(plans.reviewCandidates(eq(7L), any())).thenReturn(List.of());
        when(plans.readingCandidates(7L)).thenReturn(List.of());
        when(plans.practiceCandidates(7L)).thenReturn(List.of(practice));

        var regenerated = service.generate(7L, 30);
        assertThat(regenerated.tasks()).singleElement().satisfies(t -> assertThat(t.id()).isEqualTo(88L));
        verify(plans, times(1)).insertTask(any());
    }

    @Test void interleavesReviewReadingAndPracticeWithoutConsecutiveDuplicates() {
        var date = clock.instant().atZone(clock.getZone()).toLocalDate();
        when(plans.findPlan(eq(7L), any())).thenReturn(new StudyPlanMapper.PlanRow(11L, 7L, date, 60));
        inserted.clear();
        when(plans.tasks(7L, 11L)).thenReturn(List.of()).thenAnswer(invocation -> inserted.stream()
                .map(t -> new StudyPlanMapper.TaskRow((long) inserted.indexOf(t) + 1, 11L, 7L, t.type(), t.targetId(),
                        t.title(), t.detail(), t.minutes(), t.reason(), t.state(), t.sortOrder(), t.courseId())).toList());
        when(plans.completedMinutes(7L, 11L)).thenReturn(0);
        var r1 = new StudyPlanMapper.ReviewCandidate(); r1.setTargetId(1L); r1.setTitle("错题1"); r1.setDetail("d"); r1.setCourseId(1L);
        var r2 = new StudyPlanMapper.ReviewCandidate(); r2.setTargetId(2L); r2.setTitle("错题2"); r2.setDetail("d"); r2.setCourseId(1L);
        when(plans.reviewCandidates(eq(7L), any())).thenReturn(List.of(r1, r2));
        var rd1 = new StudyPlanMapper.ReadingCandidate(); rd1.setTargetId(11L); rd1.setTitle("阅读1"); rd1.setDetail("d"); rd1.setCourseId(1L);
        var rd2 = new StudyPlanMapper.ReadingCandidate(); rd2.setTargetId(12L); rd2.setTitle("阅读2"); rd2.setDetail("d"); rd2.setCourseId(1L);
        when(plans.readingCandidates(7L)).thenReturn(List.of(rd1, rd2));
        var p1 = new StudyPlanMapper.PracticeCandidate(); p1.setTargetId(21L); p1.setTitle("练习1"); p1.setDetail("d"); p1.setCourseId(1L); p1.setMastery(20.0);
        var p2 = new StudyPlanMapper.PracticeCandidate(); p2.setTargetId(22L); p2.setTitle("练习2"); p2.setDetail("d"); p2.setCourseId(1L); p2.setMastery(30.0);
        when(plans.practiceCandidates(7L)).thenReturn(List.of(p1, p2));
        when(plans.insertTask(any())).thenAnswer(inv -> { inserted.add(inv.getArgument(0)); return 1; });

        var result = service.generate(7L, 60, StudyPlanService.MODE_INTERLEAVED);
        assertThat(result.scheduleMode()).isEqualTo(StudyPlanService.MODE_INTERLEAVED);
        assertThat(result.tasks()).extracting(StudyPlanService.PlanTaskView::type)
                .containsExactly("REVIEW", "READING", "PRACTICE", "REVIEW", "READING", "PRACTICE");
    }

    @Test void forecastsSevenDaysAndRollsOverdueItemsIntoToday() {
        var today = clock.instant().atZone(clock.getZone()).toLocalDate();
        when(plans.activeReviewDueDates(eq(7L), any())).thenReturn(List.of(
                today.minusDays(2).atTime(9, 0),
                today.plusDays(1).atTime(10, 0)
        ));
        when(plans.flashcardDueDates(eq(7L), any())).thenReturn(List.of(
                today.minusDays(1).atTime(8, 0),
                today.atTime(12, 0),
                today.plusDays(1).atTime(14, 0)
        ));

        var forecast = service.forecast(7L, 7);
        assertThat(forecast.days()).isEqualTo(7);
        assertThat(forecast.totalDueCount()).isEqualTo(5);
        assertThat(forecast.items().getFirst().date()).isEqualTo(today);
        assertThat(forecast.items().getFirst().reviewDueCount()).isEqualTo(1);
        assertThat(forecast.items().getFirst().flashcardDueCount()).isEqualTo(2);
        assertThat(forecast.items().getFirst().estimatedMinutes()).isEqualTo(11);
        assertThat(forecast.items().get(1).date()).isEqualTo(today.plusDays(1));
        assertThat(forecast.items().get(1).totalCount()).isEqualTo(2);
    }
}
