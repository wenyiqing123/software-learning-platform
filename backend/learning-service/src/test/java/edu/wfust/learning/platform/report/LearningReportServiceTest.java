package edu.wfust.learning.platform.report;

import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LearningReportServiceTest {
    private final LearningReportMapper mapper=mock(LearningReportMapper.class);
    private final CourseMapper courses=mock(CourseMapper.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-19T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private final LearningReportService service=new LearningReportService(mapper,courses,clock);
    private final ObjectMapper json=new ObjectMapper();

    @Test
    void buildsPeriodChapterKnowledgeAndCsvReportWithoutInventingMetrics(){
        when(mapper.reading(anyLong(),isNull(),any(),any())).thenReturn(new LearningReportMapper.ReadingSummary(8L,3L,1L));
        when(mapper.practice(anyLong(),isNull(),any(),any())).thenReturn(new LearningReportMapper.PracticeSummary(4L,3L));
        when(mapper.reviews(anyLong(),isNull(),any(),any())).thenReturn(new LearningReportMapper.ReviewSummary(2L,1L));
        when(mapper.plans(anyLong(),any(),any())).thenReturn(new LearningReportMapper.PlanSummary(3L,2L,45L,30L));
        when(mapper.dailyPractice(anyLong(),isNull(),any(),any())).thenReturn(List.of(new LearningReportMapper.DailyPractice(java.time.LocalDate.of(2026,11,18),2L,1L)));
        when(mapper.dailyReading(anyLong(),isNull(),any(),any())).thenReturn(List.of(new LearningReportMapper.DailyReading(java.time.LocalDate.of(2026,11,18),1L)));
        when(mapper.chapters(anyLong(),isNull(),any(),any())).thenReturn(List.of(new LearningReportMapper.ChapterSummary(1L,"=需求分析",4L,2L,1L)));
        when(mapper.knowledge(anyLong(),isNull())).thenReturn(List.of(new LearningReportMapper.KnowledgeSummary(1L,"@需求分析",75.0,4L,3L,1L)));

        var report=service.report(7L,7,null);
        assertThat(report.reading().completedInPeriod()).isEqualTo(1);
        assertThat(report.practice().accuracy()).isEqualTo(75.0);
        assertThat(report.dailyActivity().stream().filter(row -> row.date().toString().equals("2026-11-18")).findFirst().orElseThrow().readingCompleted()).isEqualTo(1);
        assertThat(new String(service.csv(report),java.nio.charset.StandardCharsets.UTF_8))
                .contains("\"'=需求分析\"", "\"'@需求分析\"", "待复习");
    }

    @Test
    void aggregatesStudentPortfolioWithRetentionRankingTriplesAndStrictNoAnswerOrPromptLeak() {
        CourseEntity course = new CourseEntity();
        course.setId(1L);
        course.setName("软件工程");
        course.setEnabled(true);
        when(courses.selectById(1L)).thenReturn(course);
        when(mapper.reading(eq(7L), eq(1L), any(), any())).thenReturn(new LearningReportMapper.ReadingSummary(10L, 6L, 2L));
        when(mapper.practice(eq(7L), eq(1L), any(), any())).thenReturn(new LearningReportMapper.PracticeSummary(12L, 9L));
        when(mapper.reviews(eq(7L), eq(1L), any(), any())).thenReturn(new LearningReportMapper.ReviewSummary(5L, 4L));
        when(mapper.plans(eq(7L), any(), any())).thenReturn(new LearningReportMapper.PlanSummary(4L, 3L, 80L, 60L));
        when(mapper.dailyPractice(eq(7L), eq(1L), any(), any())).thenReturn(List.of());
        when(mapper.dailyReading(eq(7L), eq(1L), any(), any())).thenReturn(List.of());
        when(mapper.chapters(eq(7L), eq(1L), any(), any())).thenReturn(List.of());

        LocalDateTime now = LocalDateTime.of(2026, 11, 19, 12, 0);
        when(mapper.knowledge(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.KnowledgeSummary(11L, "设计模式", 85.0, 90.0, now, 6L, 5L, 0L),
                new LearningReportMapper.KnowledgeSummary(12L, "需求分析", 72.0, 80.0, now.minusDays(16), 8L, 5L, 2L),
                new LearningReportMapper.KnowledgeSummary(13L, "领域建模", 70.0, 74.0, now.minusDays(6), 4L, 3L, 0L)
        ));

        when(mapper.latestDiagnosisCycle(7L, 1L)).thenReturn(new LearningReportMapper.DiagnosisCycleSummary(
                21L, 1L, "软件工程", "FOUNDATION_WEAK", "ACTIVE", 60.0, 12.5, 1,
                "{\"overview\":\"需优先巩固共享先修知识点。\",\"prompt\":\"SECRET_RANKED_PROMPT\",\"evidenceHighlights\":[\"需求分析距上次练习已过 16 天\",\"关键路径薄弱待重练\"]}",
                now.minusHours(2)
        ));
        when(mapper.wrongPortfolioItems(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.WrongPortfolioRow(
                        101L, 201L, 1L, "软件工程", 12L, "需求分析", "SINGLE",
                        "数据流图加工命名规范正确的是？", 3, "UNMASTERED", now.minusDays(1),
                        "概念混淆", "未区分加工命名与数据存储命名规则", "加工用动宾短语，数据存储用名词短语",
                        "[{\"subject\":\"加工\",\"predicate\":\"命名规则\",\"object\":\"动宾短语\"},{\"subject\":\"数据存储\",\"predicate\":\"命名规则\",\"object\":\"名词短语\"}]"
                )
        ));
        when(mapper.feynmanPortfolioRecords(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.FeynmanPortfolioRow(
                        301L, 12L, "需求分析", 1L, "软件工程", 3, 2, 1, 68.5, now.minusDays(2)
                )
        ));
        when(mapper.notePortfolioItems(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.NotePortfolioRow(
                        401L, "需求边界备忘", "区分功能性需求与非功能性约束", "[\"考前重点\",\"需求工程\"]",
                        1L, "软件工程", 12L, "需求分析", null, now.minusHours(4)
                )
        ));
        when(mapper.sectionBookmarkPortfolio(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.BookmarkPortfolioRow(
                        "SECTION", 501L, "数据流图建模实战", 1L, "软件工程", 12L, "需求分析", "数据流图", now.minusHours(3)
                )
        ));
        when(mapper.pointBookmarkPortfolio(7L, 1L)).thenReturn(List.of(
                new LearningReportMapper.BookmarkPortfolioRow(
                        "KNOWLEDGE_POINT", 13L, "领域建模", 1L, "软件工程", 13L, "领域建模", "领域建模", now.minusHours(1)
                )
        ));

        var portfolio = service.portfolio(7L, 7, 1L);
        assertThat(portfolio.courseName()).isEqualTo("软件工程");
        assertThat(portfolio.diagnosis()).isNotNull();
        assertThat(portfolio.diagnosis().profileLabel()).isEqualTo("基础知识薄弱型");
        assertThat(portfolio.diagnosis().overview()).contains("优先巩固");
        assertThat(portfolio.diagnosis().evidenceHighlights()).hasSize(2);

        // 遗忘预警按 DUE -> FADING -> FRESH 风险顺序排列
        assertThat(portfolio.retentionWarnings()).extracting(LearningReportService.RetentionWarningView::pointName)
                .containsExactly("需求分析", "领域建模", "设计模式");
        assertThat(portfolio.retentionWarnings().getFirst().reviewUrgency()).isEqualTo("DUE");
        assertThat(portfolio.retentionWarnings().getFirst().daysSinceLastPractice()).isEqualTo(16L);

        assertThat(portfolio.wrongQuestions()).hasSize(1);
        assertThat(portfolio.wrongQuestions().getFirst().relatedTriples())
                .containsExactly("加工 → 命名规则 → 动宾短语", "数据存储 → 命名规则 → 名词短语");
        assertThat(portfolio.feynmanRecords().getFirst().guidanceHint()).contains("1 处概念偏差").contains("2 项关键概念遗漏");
        assertThat(portfolio.notes().getFirst().tags()).containsExactly("考前重点", "需求工程");
        assertThat(portfolio.bookmarks()).extracting(LearningReportService.BookmarkPortfolioItemView::targetId)
                .containsExactly(13L, 501L);

        String serialized = json.writeValueAsString(portfolio);
        assertThat(serialized)
                .doesNotContain("SECRET_RANKED_PROMPT")
                .doesNotContain("answerJson")
                .doesNotContain("correctAnswer")
                .doesNotContain("SM-2");
    }

    @Test
    void returnsHonestEmptyPortfolioWhenStudentHasNoRecordsYet() {
        when(mapper.knowledge(9L, null)).thenReturn(List.of());
        when(mapper.latestDiagnosisCycle(9L, null)).thenReturn(null);
        when(mapper.wrongPortfolioItems(9L, null)).thenReturn(List.of());
        when(mapper.feynmanPortfolioRecords(9L, null)).thenReturn(List.of());
        when(mapper.notePortfolioItems(9L, null)).thenReturn(List.of());
        when(mapper.sectionBookmarkPortfolio(9L, null)).thenReturn(List.of());
        when(mapper.pointBookmarkPortfolio(9L, null)).thenReturn(List.of());

        var portfolio = service.portfolio(9L, 7, null);
        assertThat(portfolio.courseName()).isEqualTo("全部启用课程");
        assertThat(portfolio.diagnosis()).isNull();
        assertThat(portfolio.retentionWarnings()).isEmpty();
        assertThat(portfolio.wrongQuestions()).isEmpty();
        assertThat(portfolio.feynmanRecords()).isEmpty();
        assertThat(portfolio.notes()).isEmpty();
        assertThat(portfolio.bookmarks()).isEmpty();
    }
}
