package edu.wfust.learning.platform.dashboard;

import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TeachingDashboardServiceTest {
    private final CourseMapper courses=mock(CourseMapper.class);
    private final TeachingDashboardMapper mapper=mock(TeachingDashboardMapper.class);
    private final TeachingDashboardService service=new TeachingDashboardService(courses,mapper,Clock.fixed(Instant.parse("2026-11-19T04:00:00Z"), ZoneId.of("Asia/Shanghai")));

    @Test void returnsAnonymousAggregatesAndWeakPoints(){
        var course=new CourseEntity();course.setId(1L);course.setName("软件工程");course.setEnabled(true);when(courses.selectById(1L)).thenReturn(course);
        when(mapper.defaultDays(1L)).thenReturn(7);
        when(mapper.overview(eq(1L),any(),any())).thenReturn(new TeachingDashboardMapper.Overview(4L,8L,3L,20L,15L,2L,62.5));
        when(mapper.dailyPractice(eq(1L),any(),any())).thenReturn(List.of(new TeachingDashboardMapper.DailyPractice(java.time.LocalDate.of(2026,11,18),3L,4L,3L)));
        when(mapper.dailyReading(eq(1L),any(),any())).thenReturn(List.of(new TeachingDashboardMapper.DailyReading(java.time.LocalDate.of(2026,11,18),2L)));
        when(mapper.weakPoints(1L)).thenReturn(List.of(new TeachingDashboardMapper.WeakPoint(2L,"数据流图",35.0,5L,3L)));
        when(mapper.commonMistakes(1L)).thenReturn(List.of(new TeachingDashboardMapper.CommonMistake(
                10L, "用例图题目", 1L, 2L, "UML 用例图", 4L, 7L, "A", "概念混淆", "混淆概念",
                "[{\"subject\":\"UML用例图\",\"predicate\":\"描述\",\"object\":\"功能边界\"}]"
        )));
        var result=service.dashboard(null,1L);
        assertThat(result.overview().activeLearners()).isEqualTo(4);assertThat(result.overview().attempts()).isEqualTo(20);assertThat(result.weakPoints()).hasSize(1);assertThat(result.dailyActivity()).anyMatch(day->day.attempts()==4&&day.completedReads()==2);
        assertThat(result.commonMistakes()).hasSize(1);
        assertThat(result.commonMistakes().getFirst().stuckTriple()).isEqualTo("UML用例图 → 描述 → 功能边界");
    }

    @Test void computesSortedAnonymousMisconceptionOverlayAndHandlesEmptyState(){
        var course=new CourseEntity();course.setId(2L);course.setName("软件测试");course.setEnabled(true);when(courses.selectById(2L)).thenReturn(course);
        when(mapper.defaultDays(2L)).thenReturn(7);
        when(mapper.overview(eq(2L),any(),any())).thenReturn(new TeachingDashboardMapper.Overview(5L,6L,4L,30L,18L,6L,55.0));
        when(mapper.dailyPractice(eq(2L),any(),any())).thenReturn(List.of());
        when(mapper.dailyReading(eq(2L),any(),any())).thenReturn(List.of());
        when(mapper.weakPoints(2L)).thenReturn(List.of(
                new TeachingDashboardMapper.WeakPoint(11L,"白盒测试",70.0,4L,2L),
                new TeachingDashboardMapper.WeakPoint(12L,"边界值分析",25.0,10L,5L)
        ));
        when(mapper.commonMistakes(2L)).thenReturn(List.of(
                new TeachingDashboardMapper.CommonMistake(
                        21L,"边界值题",2L,12L,"边界值分析",5L,9L,"B","概念混淆","忽略边界",
                        "[{\"subject\":\"边界值分析\",\"predicate\":\"补充\",\"object\":\"等价类划分\"}]"
                )
        ));
        when(mapper.pointPrerequisites(2L)).thenReturn(List.of(
                new TeachingDashboardMapper.PointPrerequisiteRow(12L, "[11]"),
                new TeachingDashboardMapper.PointPrerequisiteRow(11L, "[]")
        ));
        var overlay=service.misconceptionOverlay(7,2L);
        assertThat(overlay.nodes()).hasSize(2);
        assertThat(overlay.nodes().getFirst().knowledgePointName()).isEqualTo("边界值分析");
        assertThat(overlay.nodes().getFirst().heatScore()).isGreaterThan(overlay.nodes().getLast().heatScore());
        assertThat(overlay.edges()).containsExactly(
                new TeachingDashboardService.MisconceptionOverlayEdge(11L, 12L, "先修传导")
        );
        assertThat(overlay.briefNotice()).contains("匿名班级聚合");
    }

    @Test void misconceptionOverlayReturnsEmptyEdgesWhenNoDirectPrerequisiteExists(){
        var course=new CourseEntity();course.setId(2L);course.setName("软件测试");course.setEnabled(true);when(courses.selectById(2L)).thenReturn(course);
        when(mapper.defaultDays(2L)).thenReturn(7);
        when(mapper.overview(eq(2L),any(),any())).thenReturn(new TeachingDashboardMapper.Overview(5L,6L,4L,30L,18L,6L,55.0));
        when(mapper.dailyPractice(eq(2L),any(),any())).thenReturn(List.of());
        when(mapper.dailyReading(eq(2L),any(),any())).thenReturn(List.of());
        when(mapper.weakPoints(2L)).thenReturn(List.of(
                new TeachingDashboardMapper.WeakPoint(11L,"白盒测试",70.0,4L,2L),
                new TeachingDashboardMapper.WeakPoint(12L,"边界值分析",25.0,10L,5L)
        ));
        when(mapper.commonMistakes(2L)).thenReturn(List.of());
        when(mapper.pointPrerequisites(2L)).thenReturn(List.of(
                new TeachingDashboardMapper.PointPrerequisiteRow(11L, "[]"),
                new TeachingDashboardMapper.PointPrerequisiteRow(12L, "[999]")
        ));
        var overlay=service.misconceptionOverlay(7,2L);
        assertThat(overlay.edges()).isEmpty();
        assertThat(overlay.briefNotice()).contains("无直接先修边");
    }
}

