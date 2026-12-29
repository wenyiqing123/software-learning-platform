package edu.wfust.learning.platform.report;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.dashboard.TeachingDashboardService;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(SrlProcessMiningAnalyzerTest.Config.class)
class SrlProcessMiningAnalyzerTest {

    @Configuration(proxyBeanMethods = false)
    @MapperScan(basePackageClasses = {LearningReportMapper.class, TeachingDashboardMapper.class},
            annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:srl_fomm_it_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var cfg = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(cfg);
            return factory.getObject();
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private DataSource dataSource;

    @Autowired
    private LearningReportMapper reportMapper;

    @Autowired
    private TeachingDashboardMapper dashboardMapper;

    @Test
    void foldsConsecutiveSameStageActionsWithinNinetySecondsAndPreservesCrossWindowTransitions() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 20, 10, 0, 0);
        List<SrlProcessMiningAnalyzer.SrlActionEvent> events = List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusSeconds(25)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusSeconds(115)), // 距上一条刚好 90s -> 折叠入同一片段
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusSeconds(206)), // 距上一条 91s -> 新片段
                new SrlProcessMiningAnalyzer.SrlActionEvent("EVALUATION", t0.plusSeconds(240)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("ELABORATION", t0.plusSeconds(310))
        );

        var model = SrlProcessMiningAnalyzer.analyze(events);
        assertThat(model.totalActions()).isEqualTo(6);
        assertThat(model.episodeCount()).isEqualTo(4); // MONITORING -> MONITORING -> EVALUATION -> ELABORATION
        assertThat(model.stageCounts()).hasSize(6);
        var monitoringStage = model.stageCounts().stream()
                .filter(s -> "MONITORING".equals(s.stageCode()))
                .findFirst().orElseThrow();
        assertThat(monitoringStage.shortCode()).isEqualTo("MC.M");
        assertThat(monitoringStage.stageLabel()).isEqualTo("练习监控");
        assertThat(monitoringStage.count()).isEqualTo(2);
        assertThat(monitoringStage.sharePercent()).isEqualTo(50.0);
    }

    @Test
    void classifiesInsufficientTraceWhenEpisodeCountBelowThree() {
        var emptyModel = SrlProcessMiningAnalyzer.analyze(List.of());
        assertThat(emptyModel.totalActions()).isZero();
        assertThat(emptyModel.episodeCount()).isZero();
        assertThat(emptyModel.patternCode()).isEqualTo("INSUFFICIENT_TRACE");
        assertThat(emptyModel.patternLabel()).isEqualTo("轨迹积累中");
        assertThat(emptyModel.recommendedRoute()).isIn("/study-plan", "/courses");
        assertThat(emptyModel.stageCounts()).hasSize(6);
        assertThat(emptyModel.topTransitions()).isEmpty();
    }

    @Test
    void detectsMetacognitiveLazinessRiskOnHighAiOffloadingLoopAndSerializesExactJsonKeys() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 20, 14, 0, 0);
        // 5 个片段，4 条转移：AI -> MON, MON -> AI, AI -> AI (>90s), AI -> MON（4/4 = 1.0 offloading, 0.0 deep）
        List<SrlProcessMiningAnalyzer.SrlActionEvent> events = List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("AI_SCAFFOLD", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(2)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("AI_SCAFFOLD", t0.plusMinutes(4)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("AI_SCAFFOLD", t0.plusMinutes(7)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(9))
        );

        var model = SrlProcessMiningAnalyzer.analyze(events);
        assertThat(model.patternCode()).isEqualTo("METACOGNITIVE_LAZINESS_RISK");
        assertThat(model.patternLabel()).isEqualTo("存在元认知卸载倾向");
        assertThat(model.aiOffloadingLoopRatio()).isEqualTo(1.0);
        assertThat(model.deepRegulationRatio()).isEqualTo(0.0);
        assertThat(model.recommendedRoute()).isEqualTo("/tutor?activity=feynman");
        assertThat(model.topTransitions()).isNotEmpty();
        assertThat(model.topTransitions()).allMatch(SrlProcessMiningAnalyzer.TransitionEdgeView::isOffloadingLoop);

        JsonNode tree = JSON.valueToTree(model);
        assertThat(tree.has("totalActions")).isTrue();
        assertThat(tree.has("episodeCount")).isTrue();
        assertThat(tree.has("patternCode")).isTrue();
        assertThat(tree.has("aiOffloadingLoopRatio")).isTrue();
        assertThat(tree.has("deepRegulationRatio")).isTrue();
        assertThat(tree.path("topTransitions").get(0).has("isOffloadingLoop")).isTrue();
        assertThat(tree.path("topTransitions").get(0).path("isOffloadingLoop").asBoolean()).isTrue();
    }

    @Test
    void detectsTrialAndErrorDrillingWhenMonitoringDominatesWithoutEvaluationOrElaboration() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 20, 16, 0, 0);
        // 4 个片段：1 次 READING + 3 次跨时间窗 MONITORING（占比 75% >= 60%，且 EVALUATION + ELABORATION == 0）
        List<SrlProcessMiningAnalyzer.SrlActionEvent> events = List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("READING", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(3)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(6)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(10))
        );

        var model = SrlProcessMiningAnalyzer.analyze(events);
        assertThat(model.patternCode()).isEqualTo("TRIAL_AND_ERROR_DRILLING");
        assertThat(model.patternLabel()).isEqualTo("高频试错刷题倾向");
        assertThat(model.recommendedRoute()).isEqualTo("/wrong-book");
    }

    @Test
    void identifiesStrategicSelfRegulationOnBalancedDeepCycle() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 20, 9, 0, 0);
        // PLANNING -> READING -> MONITORING -> EVALUATION -> ELABORATION（4 条转移全部属于深层自调节边）
        List<SrlProcessMiningAnalyzer.SrlActionEvent> events = List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("PLANNING", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("READING", t0.plusMinutes(5)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(15)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("EVALUATION", t0.plusMinutes(22)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("ELABORATION", t0.plusMinutes(30))
        );

        var model = SrlProcessMiningAnalyzer.analyze(events);
        assertThat(model.patternCode()).isEqualTo("STRATEGIC_SELF_REGULATION");
        assertThat(model.patternLabel()).isEqualTo("策略性自调节协同");
        assertThat(model.deepRegulationRatio()).isEqualTo(1.0);
        assertThat(model.aiOffloadingLoopRatio()).isEqualTo(0.0);
    }

    @Test
    @SuppressWarnings("unchecked")
    void summarizesAnonymousCohortAndRefreshesLegacyCachedDashboardWithoutSrlSummary() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 21, 10, 0, 0);
        Map<Long, List<SrlProcessMiningAnalyzer.SrlActionEvent>> cohort = new LinkedHashMap<>();
        // 学生 101：策略性自调节
        cohort.put(101L, List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("PLANNING", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("READING", t0.plusMinutes(5)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(10)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("ELABORATION", t0.plusMinutes(15))
        ));
        // 学生 102：元认知卸载风险
        cohort.put(102L, List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("AI_SCAFFOLD", t0),
                new SrlProcessMiningAnalyzer.SrlActionEvent("MONITORING", t0.plusMinutes(3)),
                new SrlProcessMiningAnalyzer.SrlActionEvent("AI_SCAFFOLD", t0.plusMinutes(6))
        ));
        // 学生 103：轨迹积累中（仅 1 个动作）
        cohort.put(103L, List.of(
                new SrlProcessMiningAnalyzer.SrlActionEvent("PLANNING", t0)
        ));

        var summary = SrlProcessMiningAnalyzer.summarizeCohort(cohort);
        assertThat(summary.analyzedLearners()).isEqualTo(3);
        assertThat(summary.strategicCount()).isEqualTo(1);
        assertThat(summary.offloadingRiskCount()).isEqualTo(1);
        assertThat(summary.trialErrorCount()).isZero();
        assertThat(summary.accumulatingCount()).isEqualTo(1);
        assertThat(summary.meanDeepRegulationRatio()).isEqualTo(0.5);
        assertThat(summary.meanAiOffloadingRatio()).isEqualTo(0.5);

        String serialized = JSON.writeValueAsString(summary);
        assertThat(serialized).doesNotContain("101", "102", "103", "userId");

        // 验证旧版 10 参 DashboardView 缓存（srlSummary == null）能被兼容识别并自动刷新重算
        CourseMapper courses = mock(CourseMapper.class);
        TeachingDashboardMapper tdMapper = mock(TeachingDashboardMapper.class);
        RedisCacheClient cache = mock(RedisCacheClient.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneId.of("Asia/Shanghai"));

        when(cache.currentVersion(anyString())).thenReturn("v1");
        var legacyCached = new TeachingDashboardService.DashboardView(
                LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 21), 7, null, "全部启用课程",
                new TeachingDashboardService.OverviewView(2, 8, 4, 10, 8, 1, 75.0),
                List.of(), List.of(), null, List.of()
        );
        assertThat(legacyCached.srlSummary()).isNull();
        when(cache.get(anyString(), eq(TeachingDashboardService.DashboardView.class))).thenReturn(Optional.of(legacyCached));
        when(tdMapper.overview(any(), any(), any())).thenReturn(new TeachingDashboardMapper.Overview(2L, 8L, 4L, 10L, 8L, 1L, 75.0));
        when(tdMapper.dailyPractice(any(), any(), any())).thenReturn(List.of());
        when(tdMapper.dailyReading(any(), any(), any())).thenReturn(List.of());
        when(tdMapper.weakPoints(any())).thenReturn(List.of());
        when(tdMapper.commonMistakes(any())).thenReturn(List.of());
        when(tdMapper.recentStudentSrlEvents(any(), any(), any())).thenReturn(List.of(
                new TeachingDashboardMapper.CohortSrlEventRow(101L, "PLANNING", t0),
                new TeachingDashboardMapper.CohortSrlEventRow(101L, "READING", t0.plusMinutes(5)),
                new TeachingDashboardMapper.CohortSrlEventRow(101L, "MONITORING", t0.plusMinutes(10))
        ));

        ObjectProvider<Clock> clockProvider = mock(ObjectProvider.class);
        when(clockProvider.getIfAvailable()).thenReturn(fixedClock);
        ObjectProvider<RedisCacheClient> cacheProvider = mock(ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cache);

        var tdService = new TeachingDashboardService(courses, tdMapper, clockProvider, null, cacheProvider);
        var refreshed = tdService.dashboard(7, null);
        assertThat(refreshed.srlSummary()).isNotNull();
        assertThat(refreshed.srlSummary().analyzedLearners()).isEqualTo(1);
        assertThat(refreshed.srlSummary().strategicCount()).isEqualTo(1);
    }

    @Test
    void executesH2MysqlUnionAllQueriesAcrossAllSixStagesAndExcludesAdmins() {
        String baseSql = """
                DROP ALL OBJECTS;
                CREATE TABLE sys_user (
                    id BIGINT PRIMARY KEY,
                    username VARCHAR(60),
                    display_name VARCHAR(80),
                    role VARCHAR(20) NOT NULL DEFAULT 'STUDENT'
                );
                CREATE TABLE course (
                    id BIGINT PRIMARY KEY,
                    code VARCHAR(40),
                    name VARCHAR(120),
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE course_chapter (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    name VARCHAR(120),
                    sort_order INT NOT NULL DEFAULT 1
                );
                CREATE TABLE knowledge_point (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT,
                    name VARCHAR(160) NOT NULL,
                    graph_entity VARCHAR(200),
                    sort_order INT NOT NULL DEFAULT 1,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE course_study_section (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    chapter_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    title VARCHAR(160) NOT NULL
                );
                CREATE TABLE course_study_progress (
                    user_id BIGINT NOT NULL,
                    section_id BIGINT NOT NULL,
                    completed BOOLEAN NOT NULL DEFAULT FALSE,
                    updated_at TIMESTAMP(6) NOT NULL,
                    PRIMARY KEY (user_id, section_id)
                );
                CREATE TABLE quiz_question (
                    id BIGINT PRIMARY KEY,
                    course_id BIGINT NOT NULL,
                    knowledge_point_id BIGINT,
                    question_type VARCHAR(20) NOT NULL,
                    stem TEXT NOT NULL,
                    answer_json JSON NOT NULL,
                    explanation TEXT NOT NULL,
                    difficulty TINYINT DEFAULT 2,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE
                );
                CREATE TABLE quiz_attempt (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    submitted_answer_json JSON NOT NULL,
                    is_correct BOOLEAN NOT NULL,
                    submitted_at TIMESTAMP(6) NOT NULL
                );
                CREATE TABLE wrong_question (
                    id BIGINT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    wrong_count INT NOT NULL DEFAULT 1,
                    status VARCHAR(20) NOT NULL DEFAULT 'UNMASTERED',
                    last_wrong_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    mastered_at TIMESTAMP(6) NULL
                );
                CREATE TABLE ai_experiment_run (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT
                );
                """;
        new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V5__tutor_sessions_and_evaluation.sql"),
                new ClassPathResource("db/migration/V6__spaced_review_and_daily_plans.sql"),
                new ClassPathResource("db/migration/V10__learning_notes_and_bookmarks.sql"),
                new ClassPathResource("db/migration/V18__flashcard_review_state.sql"),
                new ClassPathResource("db/migration/V20__cognitive_diagnosis_closed_loop.sql"),
                new ClassPathResource("db/migration/V21__wrong_question_closed_loop.sql")
        ).execute(dataSource);

        String seedSql = """
                INSERT INTO sys_user VALUES (1, 'admin', '王教师', 'ADMIN'), (11, 'stu11', '李同学', 'STUDENT');
                INSERT INTO course VALUES (1, 'SE-1', '软件工程', TRUE);
                INSERT INTO course_chapter VALUES (10, 1, '需求工程', 1);
                INSERT INTO knowledge_point VALUES (100, 1, 10, '需求分析', '需求分析', 1, TRUE);
                INSERT INTO course_study_section VALUES (400, 1, 10, 100, '需求获取');
                INSERT INTO quiz_question VALUES (500, 1, 100, 'SINGLE', '题目', '["A"]', '解析', 1, TRUE);
                INSERT INTO wrong_question (id, user_id, question_id, wrong_count, status) VALUES (600, 11, 500, 1, 'UNMASTERED');

                INSERT INTO daily_study_plan (id, user_id, plan_date, budget_minutes, created_at, updated_at)
                VALUES (1, 11, '2026-12-20', 45, '2026-12-20 09:00:00', '2026-12-20 09:00:00'),
                       (2, 1,  '2026-12-20', 45, '2026-12-20 09:01:00', '2026-12-20 09:01:00');

                INSERT INTO course_study_progress (user_id, section_id, completed, updated_at)
                VALUES (11, 400, TRUE, '2026-12-20 09:10:00'),
                       (1,  400, TRUE, '2026-12-20 09:11:00');

                INSERT INTO ai_session (id, user_id, title, created_at, updated_at)
                VALUES (700, 11, '助教会话', '2026-12-20 09:20:00', '2026-12-20 09:20:00'),
                       (701, 1,  '管理员测试', '2026-12-20 09:20:00', '2026-12-20 09:20:00');
                INSERT INTO ai_message (session_id, role, content, created_at)
                VALUES (700, 'USER', '请问数据流图怎么画？', '2026-12-20 09:21:00'),
                       (700, 'ASSISTANT', '回答内容不应计入学生发起动作', '2026-12-20 09:21:05'),
                       (701, 'USER', '管理员提问不应计入班级统计', '2026-12-20 09:22:00');

                INSERT INTO quiz_attempt (id, user_id, question_id, submitted_answer_json, is_correct, submitted_at)
                VALUES (800, 11, 500, '["A"]', TRUE, '2026-12-20 09:30:00'),
                       (801, 1,  500, '["A"]', TRUE, '2026-12-20 09:31:00');

                INSERT INTO flashcard_review_state (user_id, knowledge_point_id, recall_rating, review_count, interval_minutes, next_due_at, last_reviewed_at)
                VALUES (11, 100, 3, 1, 1440, '2026-12-21 09:40:00', '2026-12-20 09:40:00');

                INSERT INTO feynman_diagnosis_record (user_id, knowledge_point_id, covered_count, missing_count, misconception_count, comprehension_score, created_at)
                VALUES (11, 100, 4, 0, 0, 92.00, '2026-12-20 09:50:00');
                """;
        new ResourceDatabasePopulator(new ByteArrayResource(seedSql.getBytes(StandardCharsets.UTF_8))).execute(dataSource);

        LocalDateTime start = LocalDateTime.of(2026, 12, 19, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 22, 0, 0);

        var studentEvents = reportMapper.srlActionEvents(11L, 1L, start, end);
        assertThat(studentEvents).extracting(LearningReportMapper.SrlActionRow::stageCode)
                .containsExactly("PLANNING", "READING", "AI_SCAFFOLD", "MONITORING", "EVALUATION", "ELABORATION");

        var cohortEvents = dashboardMapper.recentStudentSrlEvents(1L, start, end);
        assertThat(cohortEvents).isNotEmpty();
        assertThat(cohortEvents).allMatch(e -> Long.valueOf(11L).equals(e.userId()));
        assertThat(cohortEvents).extracting(TeachingDashboardMapper.CohortSrlEventRow::stageCode)
                .containsExactly("PLANNING", "READING", "AI_SCAFFOLD", "MONITORING", "EVALUATION", "ELABORATION");
    }
}
