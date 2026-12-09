package edu.wfust.learning.platform.diagnosis;

import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.config.ApiExceptionHandler;
import edu.wfust.learning.platform.dashboard.TeachingDashboardService;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.knowledge.MasteryMapService;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.FeynmanDiagnosisRecordMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.LearningReportMapper;
import edu.wfust.learning.platform.mapper.MasteryMapMapper;
import edu.wfust.learning.platform.mapper.TeachingDashboardMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.report.LearningReportService;
import jakarta.servlet.DispatcherType;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 端到端闭环工作流测试：鉴权隔离、费曼沉淀、LLM 离线降级、再诊断增益与二次强化微调。
 */
@SpringJUnitConfig(CognitiveDiagnosisWorkflowTest.Config.class)
@WebAppConfiguration
class CognitiveDiagnosisWorkflowTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-11-30T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    @MapperScan(basePackageClasses = CognitiveDiagnosisMapper.class, annotationClass = org.apache.ibatis.annotations.Mapper.class)
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:cd_workflow_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            return ds;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var config = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            config.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(config);
            return factory.getObject();
        }

        @Bean
        StringRedisTemplate redisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        AiLearningGuidanceClient aiLearningGuidanceClient() {
            RestClient failingClient = mock(RestClient.class);
            when(failingClient.post()).thenThrow(new RestClientException("ai-service offline"));
            return new AiLearningGuidanceClient(failingClient);
        }

        @Bean
        CognitiveDiagnosisService cognitiveDiagnosisService(
                CourseMapper courseMapper,
                KnowledgePointMapper pointMapper,
                KnowledgeMasteryMapper masteryMapper,
                WrongQuestionMapper wrongQuestionMapper,
                CognitiveDiagnosisMapper diagnosisMapper,
                FeynmanDiagnosisRecordMapper feynmanRecordMapper,
                CognitiveDiagnosisCycleMapper cycleMapper,
                AiLearningGuidanceClient guidanceClient,
                StringRedisTemplate redis
        ) {
            return new CognitiveDiagnosisService(
                    courseMapper, pointMapper, masteryMapper, wrongQuestionMapper,
                    diagnosisMapper, feynmanRecordMapper, cycleMapper,
                    guidanceClient, redis, JSON, FIXED_CLOCK
            );
        }

        @Bean
        CognitiveDiagnosisController cognitiveDiagnosisController(CognitiveDiagnosisService service) {
            return new CognitiveDiagnosisController(service);
        }

        @Bean
        ApiExceptionHandler apiExceptionHandler() {
            return new ApiExceptionHandler();
        }

        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .exceptionHandling(errors -> errors.authenticationEntryPoint((req, res, ex) -> res.sendError(401)))
                    .authorizeHttpRequests(auth -> auth
                            .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                            .anyRequest().authenticated())
                    .build();
        }
    }

    @Autowired
    WebApplicationContext wac;
    @Autowired
    DataSource dataSource;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    CognitiveDiagnosisMapper diagnosisMapper;
    @Autowired
    CourseMapper courseMapper;
    @Autowired
    KnowledgePointMapper pointMapper;
    @Autowired
    KnowledgeMasteryMapper masteryMapper;

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(wac).apply(springSecurity()).build();
        String baseSql = """
                DROP ALL OBJECTS;
                CREATE TABLE sys_user (id BIGINT PRIMARY KEY, username VARCHAR(60), display_name VARCHAR(80), role VARCHAR(20) NOT NULL DEFAULT 'STUDENT');
                CREATE TABLE course (id BIGINT PRIMARY KEY, code VARCHAR(40), name VARCHAR(120), term VARCHAR(40), description VARCHAR(500), graph_space_id INT DEFAULT 1, enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE course_chapter (id BIGINT PRIMARY KEY, course_id BIGINT, name VARCHAR(120), sort_order INT DEFAULT 0);
                CREATE TABLE knowledge_point (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, chapter_id BIGINT, name VARCHAR(160) NOT NULL, graph_entity VARCHAR(200), description VARCHAR(800), prerequisites_json TEXT, sort_order INT DEFAULT 0, enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE knowledge_mastery (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, knowledge_point_id BIGINT NOT NULL, mastery_score DECIMAL(5,2) NOT NULL DEFAULT 0.00, peak_mastery DECIMAL(5,2) NOT NULL DEFAULT 0.00, attempt_count INT NOT NULL DEFAULT 0, correct_count INT NOT NULL DEFAULT 0, last_studied_at TIMESTAMP(6) NULL);
                CREATE TABLE quiz_question (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, knowledge_point_id BIGINT, difficulty TINYINT DEFAULT 2, enabled BOOLEAN NOT NULL DEFAULT TRUE);
                CREATE TABLE quiz_attempt (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, question_id BIGINT NOT NULL, is_correct TINYINT(1) NOT NULL, submitted_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6));
                CREATE TABLE wrong_question (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, question_id BIGINT NOT NULL, wrong_count INT NOT NULL DEFAULT 1, status VARCHAR(20) NOT NULL DEFAULT 'UNMASTERED');
                CREATE TABLE course_study_section (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, chapter_id BIGINT NOT NULL, knowledge_point_id BIGINT NOT NULL, title VARCHAR(160) NOT NULL);
                CREATE TABLE course_study_progress (user_id BIGINT NOT NULL, section_id BIGINT NOT NULL, completed BOOLEAN NOT NULL DEFAULT FALSE, PRIMARY KEY (user_id, section_id));
                CREATE TABLE micro_lesson_draft (id BIGINT PRIMARY KEY, course_id BIGINT NOT NULL, section_id BIGINT NOT NULL, title VARCHAR(160) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PUBLISHED');
                CREATE TABLE flashcard_review_state (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL, knowledge_point_id BIGINT NOT NULL, review_count INT NOT NULL DEFAULT 0, next_due_at TIMESTAMP(6) NOT NULL);
                """;
        new ResourceDatabasePopulator(
                new ByteArrayResource(baseSql.getBytes(StandardCharsets.UTF_8)),
                new ClassPathResource("db/migration/V20__cognitive_diagnosis_closed_loop.sql")
        ).execute(dataSource);

        jdbc.update("INSERT INTO sys_user VALUES (11, 'stu11', '学生A', 'STUDENT'), (12, 'stu12', '学生B', 'STUDENT'), (1, 'admin', '教师', 'ADMIN')");
        jdbc.update("INSERT INTO course VALUES (1, 'SE-2026', '软件工程', '2026 秋季', 'desc', 1, TRUE)");
        jdbc.update("INSERT INTO course_chapter VALUES (10, 1, '需求工程', 1)");
        jdbc.update("INSERT INTO knowledge_point (id, course_id, chapter_id, name, graph_entity, description, prerequisites_json, sort_order, enabled) VALUES " +
                "(101, 1, 10, '需求分析', '需求分析', 'd', '[]', 1, TRUE)," +
                "(102, 1, 10, '数据流图DFD', '数据流图DFD', 'd', '[101]', 2, TRUE)");
        jdbc.update("INSERT INTO course_study_section VALUES (201, 1, 10, 101, '需求分析小节'), (202, 1, 10, 102, '数据流图小节')");
        jdbc.update("INSERT INTO quiz_question (id, course_id, knowledge_point_id, difficulty, enabled) VALUES (301, 1, 101, 2, TRUE), (302, 1, 102, 2, TRUE)");
        // 学生 11 初始：101 与 102 各做错 1 题 -> theta 均低于 60%
        jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct) VALUES (11, 301, 0), (11, 302, 0)");
    }

    @Test
    void enforcesRoleBoundariesFeynmanSyncFallbackGuidanceAndRediagnosisClosure() throws Exception {
        // 1. 匿名 401，管理员 403
        mvc.perform(get("/api/diagnosis/learning-pathway"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/diagnosis/learning-pathway").with(user("1").roles("ADMIN")))
                .andExpect(status().isForbidden());

        // 2. 学生 11 获取初诊路径（ai-service 离线时降级为 RULE_FALLBACK）
        String pathwayBody = mvc.perform(get("/api/diagnosis/learning-pathway").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.profileType").value("FOUNDATION_WEAK"))
                .andExpect(jsonPath("$.guidance.source").value("RULE_FALLBACK"))
                .andExpect(jsonPath("$.pathwaySteps.length()").value(2))
                .andExpect(jsonPath("$.pathwaySteps[0].knowledgePointId").value(101))
                .andExpect(jsonPath("$.pathwaySteps[1].knowledgePointId").value(102))
                .andExpect(jsonPath("$.activeCycle.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode pathwayJson = JSON.readTree(pathwayBody);
        long cycleId = pathwayJson.path("activeCycle").path("cycleId").asLong();

        // 3. 学生 12 越权访问/再诊断学生 11 的周期必须返回 404
        mvc.perform(post("/api/diagnosis/cycles/{id}/rediagnose", cycleId).with(user("12").roles("STUDENT")))
                .andExpect(status().isNotFound());

        // 4. 学生 11 完成 101「需求分析」学习与费曼自检（补齐正确答题 + 费曼 100 分），102「数据流图」维持低分未显著提升
        jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct) VALUES (11, 301, 1), (11, 301, 1), (11, 301, 1)");
        mvc.perform(post("/api/diagnosis/feynman-records")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"knowledgePointName\":\"需求分析\",\"courseId\":1,\"coveredCount\":4,\"missingCount\":0,\"misconceptionCount\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.knowledgePointId").value(101))
                .andExpect(jsonPath("$.comprehensionScore").value(100.0));
        verify(redis).delete("slp:recommendation:11");

        // 5. 触发再诊断：101 应达标移出薄弱集（RESOLVED），102 增幅不足应触发资源切换二次强化（NEEDS_REINFORCEMENT）
        String rediagBody = mvc.perform(post("/api/diagnosis/cycles/{id}/rediagnose", cycleId).with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedWeakCount").value(1))
                .andExpect(jsonPath("$.nodeDeltas[0].knowledgePointId").value(101))
                .andExpect(jsonPath("$.nodeDeltas[0].outcome").value("RESOLVED"))
                .andExpect(jsonPath("$.nodeDeltas[1].knowledgePointId").value(102))
                .andExpect(jsonPath("$.nodeDeltas[1].outcome").value("NEEDS_REINFORCEMENT"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode rediagJson = JSON.readTree(rediagBody);
        String switchedRoute = rediagJson.path("nodeDeltas").get(1).path("adjustedRoute").asText();
        assertThat(switchedRoute).startsWith("/tutor?activity=feynman&entity=");

        // 5.1 幂等重入校验：对已 COMPLETED 周期重复再诊断不改变历史快照并原样返回
        jdbc.update("INSERT INTO quiz_attempt (user_id, question_id, is_correct) VALUES (11, 302, 1), (11, 302, 1), (11, 302, 1)");
        String repeatedBody = mvc.perform(post("/api/diagnosis/cycles/{id}/rediagnose", cycleId).with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolvedWeakCount").value(1))
                .andExpect(jsonPath("$.nodeDeltas[1].outcome").value("NEEDS_REINFORCEMENT"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JSON.readTree(repeatedBody)).isEqualTo(rediagJson);

        // 6. 验证 MasteryMapService、TeachingDashboardService、LearningReportService 联动扩展可用
        MasteryMapMapper mapMapper = mock(MasteryMapMapper.class);
        when(mapMapper.dueCounts(11L)).thenReturn(List.of());
        var masteryMap = new MasteryMapService(courseMapper, pointMapper, masteryMapper, mapMapper, JSON, FIXED_CLOCK, diagnosisMapper)
                .map(1L, 11L);
        assertThat(masteryMap.nodes().getFirst().feynmanScore()).isEqualTo(100.0);

        TeachingDashboardMapper dashMapper = mock(TeachingDashboardMapper.class);
        when(dashMapper.defaultDays(1L)).thenReturn(7);
        when(dashMapper.overview(any(), any(), any())).thenReturn(new TeachingDashboardMapper.Overview(1L, 2L, 0L, 4L, 3L, 0L, 60.0));
        when(dashMapper.dailyPractice(any(), any(), any())).thenReturn(List.of());
        when(dashMapper.dailyReading(any(), any(), any())).thenReturn(List.of());
        when(dashMapper.weakPoints(1L)).thenReturn(List.of());
        var dashView = new TeachingDashboardService(courseMapper, dashMapper, FIXED_CLOCK, diagnosisMapper).dashboard(null, 1L);
        assertThat(dashView.diagnosisSummary().completedCycles()).isEqualTo(1L);
        assertThat(dashView.diagnosisSummary().profiles()).singleElement()
                .satisfies(p -> assertThat(p.profileType()).isEqualTo("FOUNDATION_WEAK"));

        LearningReportMapper reportMapper = mock(LearningReportMapper.class);
        when(reportMapper.reading(any(), any(), any(), any())).thenReturn(new LearningReportMapper.ReadingSummary(2L, 0L, 0L));
        when(reportMapper.practice(any(), any(), any(), any())).thenReturn(new LearningReportMapper.PracticeSummary(4L, 3L));
        when(reportMapper.reviews(any(), any(), any(), any())).thenReturn(new LearningReportMapper.ReviewSummary(0L, 0L));
        when(reportMapper.plans(any(), any(), any())).thenReturn(new LearningReportMapper.PlanSummary(0L, 0L, 0L, 0L));
        when(reportMapper.dailyPractice(any(), any(), any(), any())).thenReturn(List.of());
        when(reportMapper.dailyReading(any(), any(), any(), any())).thenReturn(List.of());
        when(reportMapper.chapters(any(), any(), any(), any())).thenReturn(List.of());
        when(reportMapper.knowledge(any(), any())).thenReturn(List.of());
        var reportService = new LearningReportService(reportMapper, courseMapper, FIXED_CLOCK, diagnosisMapper);
        var report = reportService.report(11L, 7, 1L);
        assertThat(report.diagnosisClosure().completedCycles()).isEqualTo(1L);
        assertThat(report.diagnosisClosure().resolvedWeakPoints()).isEqualTo(1L);
        assertThat(new String(reportService.csv(report), StandardCharsets.UTF_8)).contains("导学闭环");

        // 7. 开启新一轮周期后再启动新周期令前周期变为 SUPERSEDED，对 SUPERSEDED 周期再诊断应返回 409 Conflict
        String secondBody = mvc.perform(post("/api/diagnosis/cycles/start").param("courseId", "1").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeCycle.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        long secondCycleId = JSON.readTree(secondBody).path("activeCycle").path("cycleId").asLong();

        mvc.perform(post("/api/diagnosis/cycles/start").param("courseId", "1").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeCycle.status").value("ACTIVE"));

        mvc.perform(post("/api/diagnosis/cycles/{id}/rediagnose", secondCycleId).with(user("11").roles("STUDENT")))
                .andExpect(status().isConflict());
    }
}
