package edu.wfust.learning.platform.tutor;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.config.ApiExceptionHandler;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import jakarta.servlet.DispatcherType;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(AdminUnresolvedGraphUpsertTest.Config.class)
@WebAppConfiguration
class AdminUnresolvedGraphUpsertTest {

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    static class Config {
        @Bean
        DataSource dataSource() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:tuq_graph_upsert_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            ds.setUser("sa");
            ds.setPassword("");
            return ds;
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        UnresolvedQuestionNotificationBroker notificationBroker() {
            return new UnresolvedQuestionNotificationBroker();
        }

        @Bean
        PythonGraphClient pythonGraphClient() {
            return mock(PythonGraphClient.class);
        }

        @Bean
        RedisCacheClient redisCacheClient() {
            return mock(RedisCacheClient.class);
        }

        @Bean
        TutorUnresolvedQuestionService unresolvedQuestionService(
                JdbcTemplate db,
                UnresolvedQuestionNotificationBroker broker,
                RedisCacheClient cache,
                PlatformTransactionManager txManager,
                PythonGraphClient graphClient
        ) {
            return new TutorUnresolvedQuestionService(
                    db, broker, null, null, null, null, null,
                    Clock.systemDefaultZone(), cache, txManager, graphClient
            );
        }

        @Bean
        AdminUnresolvedQuestionController adminController(TutorUnresolvedQuestionService service) {
            return new AdminUnresolvedQuestionController(service);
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
    private WebApplicationContext wac;

    @Autowired
    private JdbcTemplate db;

    @Autowired
    private PythonGraphClient graphClient;

    @Autowired
    private RedisCacheClient cacheClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).apply(springSecurity()).build();
        reset(graphClient, cacheClient);

        db.execute("DROP TABLE IF EXISTS tutor_unresolved_question");
        db.execute("DROP TABLE IF EXISTS ai_session");
        db.execute("DROP TABLE IF EXISTS knowledge_point");
        db.execute("DROP TABLE IF EXISTS course");
        db.execute("DROP TABLE IF EXISTS sys_user");

        db.execute("CREATE TABLE sys_user (id BIGINT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(60) NOT NULL, display_name VARCHAR(80) NOT NULL, role VARCHAR(20) NOT NULL)");
        db.execute("CREATE TABLE ai_session (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, title VARCHAR(120) NOT NULL)");
        db.execute("CREATE TABLE course (id BIGINT AUTO_INCREMENT PRIMARY KEY, code VARCHAR(40) NOT NULL, name VARCHAR(120) NOT NULL, enabled TINYINT(1) NOT NULL DEFAULT 1)");
        db.execute("CREATE TABLE knowledge_point (id BIGINT AUTO_INCREMENT PRIMARY KEY, course_id BIGINT NOT NULL, name VARCHAR(160) NOT NULL, graph_entity VARCHAR(200) NOT NULL, enabled TINYINT(1) NOT NULL DEFAULT 1)");

        try (var in = getClass().getResourceAsStream("/db/migration/V19__tutor_unresolved_questions.sql")) {
            assertThat(in).isNotNull();
            String ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci", "");
            db.execute(ddl);
        }

        db.update("INSERT INTO sys_user (id, username, display_name, role) VALUES (1, 'teacher_admin', '王教师', 'ADMIN')");
        db.update("INSERT INTO sys_user (id, username, display_name, role) VALUES (11, 'student_a', '李同学', 'STUDENT')");
        db.update("INSERT INTO course (id, code, name, enabled) VALUES (3, 'SE-2026', '软件工程', 1)");
        db.update("INSERT INTO knowledge_point (id, course_id, name, graph_entity, enabled) VALUES (30, 3, 'UML 用例图', '用例图', 1)");
    }

    @Test
    void enforcesAdminRoleAndRejectsAnonymousOrStudentOnGraphUpsert() throws Exception {
        String payload = """
                {
                  "triples": [
                    { "subject": "用例图", "predicate": "包含", "object": "参与者" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/admin/unresolved-questions/1/graph-upsert")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/admin/unresolved-questions/1/graph-upsert")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        verifyNoInteractions(graphClient);
    }

    @Test
    void returnsNotFoundWhenQuestionDoesNotExist() throws Exception {
        String payload = """
                {
                  "triples": [
                    { "subject": "用例图", "predicate": "包含", "object": "参与者" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/admin/unresolved-questions/999/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isNotFound());

        verifyNoInteractions(graphClient);
    }

    @Test
    void returnsConflictWhenTicketIsPendingOrTeacherReplyBlank() throws Exception {
        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, status, student_read)
                VALUES (101, 11, '用例图中 include 与 extend 有何区别？', 'PENDING', 0)
                """);
        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, status, teacher_reply, student_read)
                VALUES (102, 11, '什么是限界上下文？', 'RESOLVED', '   ', 0)
                """);

        String payload = """
                {
                  "triples": [
                    { "subject": "include关系", "predicate": "用于", "object": "提取公共必选步骤" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/admin/unresolved-questions/101/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("请先提交并发布教师解答，再执行知识图谱反哺入库"));

        mockMvc.perform(post("/api/admin/unresolved-questions/102/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("请先提交并发布教师解答，再执行知识图谱反哺入库"));

        verifyNoInteractions(graphClient);
    }

    @Test
    void rejectsSelfLoopControlCharBlankAndEmptyTriplesWithBadRequest() throws Exception {
        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, knowledge_point_hint, status, teacher_reply, replied_by, student_read)
                VALUES (103, 11, 'DDD 限界上下文怎么理解？', '领域驱动设计', 'RESOLVED', '限界上下文定义了领域模型的语义边界。', 1, 0)
                """);

        // 自环（忽略大小写）
        String selfLoopPayload = """
                {
                  "triples": [
                    { "subject": "BoundedContext", "predicate": "等价于", "object": "boundedcontext" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/admin/unresolved-questions/103/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(selfLoopPayload))
                .andExpect(status().isBadRequest());

        // 仅含控制字符的主语在清洗后变空 -> 400
        String controlOnlyPayload = """
                {
                  "triples": [
                    { "subject": "\\u0007\\u0000 ", "predicate": "界定", "object": "领域模型边界" }
                  ]
                }
                """;
        mockMvc.perform(post("/api/admin/unresolved-questions/103/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(controlOnlyPayload))
                .andExpect(status().isBadRequest());

        // 空三元组列表 -> 400
        mockMvc.perform(post("/api/admin/unresolved-questions/103/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"triples\":[]}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(graphClient);
    }

    @Test
    void returnsServiceUnavailableWhenGraphClientNotConfigured() {
        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, status, teacher_reply, replied_by, student_read)
                VALUES (104, 11, '软件维护分哪几类？', 'RESOLVED', '分为纠错性、适应性、完善性和预防性维护。', 1, 0)
                """);
        var serviceWithoutGraph = new TutorUnresolvedQuestionService(db, new UnresolvedQuestionNotificationBroker());
        var req = new TutorUnresolvedQuestionService.GraphUpsertRequest(
                null,
                List.of(new TutorUnresolvedQuestionService.GraphTripleDraftItem("软件维护", "包含", "适应性维护", null))
        );

        assertThatThrownBy(() -> serviceWithoutGraph.adminUpsertToGraph(104L, req))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .satisfies(ex -> assertThat(((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value()).isEqualTo(503));
    }

    @Test
    @SuppressWarnings("unchecked")
    void resolvesCourseNameAssemblesProvenanceExecutesOutsideDbTransactionAndEvictsSingleKeys() throws Exception {
        String longReply = "在 UML 用例图中，include 表示每次执行基用例时必然包含的公共步骤，而 extend 表示在特定扩展点按条件触发的可选扩展行为。"
                + "设计时应先理清主成功场景，再提取多处复用的公共子目标，避免把顺序流程误画成用例包含关系；对于异常分支与可选增值步骤则优先记入用例规约或使用扩展关系表达，保持模型简洁清晰且边界明确，便于开发团队、业务相关者与测试工程师共同对齐验收标准并持续维护可追踪性。";
        assertThat(longReply.length()).isGreaterThan(180);

        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, knowledge_point_hint, status, teacher_reply, replied_by, student_read)
                VALUES (105, 11, 'UML 用例图里 include 和 extend 怎么区分？', 'UML 用例图', 'RESOLVED', ?, 1, 0)
                """, longReply);

        AtomicBoolean txActiveDuringHttp = new AtomicBoolean(true);
        final List<PythonGraphClient.TripleUpsertItem>[] capturedItems = new List[1];

        when(graphClient.upsertTriples(eq(3), anyString(), anyList())).thenAnswer(invocation -> {
            txActiveDuringHttp.set(TransactionSynchronizationManager.isActualTransactionActive());
            capturedItems[0] = invocation.getArgument(2);
            return new PythonGraphClient.TriplesUpsertResponse(
                    3,
                    2,
                    2,
                    0,
                    List.of(),
                    List.of("用例图", "include关系", "额外关联实体")
            );
        });

        String payload = """
                {
                  "triples": [
                    {
                      "subject": "  用例图\\u0007 ",
                      "predicate": " 包含关系 ",
                      "object": " include关系 ",
                      "evidenceQuote": "   "
                    },
                    {
                      "subject": "extend关系",
                      "predicate": "表达",
                      "object": "条件可选扩展行为",
                      "evidenceQuote": "extend 表示在特定扩展点按条件触发的可选扩展行为"
                    }
                  ]
                }
                """;

        mockMvc.perform(post("/api/admin/unresolved-questions/105/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questionId").value(105))
                .andExpect(jsonPath("$.spaceId").value(3))
                .andExpect(jsonPath("$.sourceDocument").value("教师答疑#105"))
                .andExpect(jsonPath("$.insertedVertices").value(2))
                .andExpect(jsonPath("$.insertedEdges").value(2))
                .andExpect(jsonPath("$.skippedDuplicates").value(0))
                .andExpect(jsonPath("$.affectedEntities.length()").value(3));

        // 铁律：外部 HTTP 严禁处于 DB 事务中
        assertThat(txActiveDuringHttp.get()).isFalse();

        // 自动匹配知识点所属启用课程名 "软件工程"
        verify(graphClient).upsertTriples(eq(3), eq("软件工程"), anyList());
        assertThat(capturedItems[0]).hasSize(2);
        var first = capturedItems[0].get(0);
        assertThat(first.subject()).isEqualTo("用例图");
        assertThat(first.predicate()).isEqualTo("包含关系");
        assertThat(first.object()).isEqualTo("include关系");
        assertThat(first.sourceDocument()).isEqualTo("教师答疑#105");
        assertThat(first.section()).isEqualTo("UML 用例图");
        assertThat(first.slideNumbers()).isEmpty();
        assertThat(first.evidenceQuote()).hasSize(180).isEqualTo(longReply.substring(0, 180));
        assertThat(first.subjectName()).isEqualTo("软件工程");

        var second = capturedItems[0].get(1);
        assertThat(second.evidenceQuote()).isEqualTo("extend 表示在特定扩展点按条件触发的可选扩展行为");

        // 单键删除所有提交主语、宾语及返回 affectedEntities（去重后 5 个实体）
        for (String entity : List.of("用例图", "include关系", "extend关系", "条件可选扩展行为", "额外关联实体")) {
            verify(cacheClient, times(1)).delete(RedisKeys.graphEntity(3, entity));
        }
    }

    @Test
    void fallsBackToDefaultSubjectNameAndQuestionSummaryWhenHintAndCourseUnmatched() throws Exception {
        db.update("""
                INSERT INTO tutor_unresolved_question (id, student_id, question_text, knowledge_point_hint, status, teacher_reply, replied_by, student_read)
                VALUES (106, 11, '量子拓扑纠错码的稳定子测量算符如何构造？', NULL, 'RESOLVED', '通过泡利算符张量积构造对易稳定子生成元。', 1, 0)
                """);

        when(graphClient.upsertTriples(eq(3), eq("课程知识图谱"), anyList())).thenReturn(
                new PythonGraphClient.TriplesUpsertResponse(3, 2, 1, 0, List.of(), List.of("稳定子生成元"))
        );

        String payload = """
                {
                  "triples": [
                    { "subject": "稳定子生成元", "predicate": "构造自", "object": "泡利算符张量积" }
                  ]
                }
                """;

        mockMvc.perform(post("/api/admin/unresolved-questions/106/graph-upsert")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceDocument").value("教师答疑#106"));

        verify(graphClient).upsertTriples(eq(3), eq("课程知识图谱"), anyList());
    }
}
