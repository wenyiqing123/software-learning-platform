package edu.wfust.learning.platform.tutor;

import edu.wfust.learning.platform.config.ApiExceptionHandler;
import jakarta.servlet.DispatcherType;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(TutorUnresolvedQuestionWorkflowTest.Config.class)
@WebAppConfiguration
class TutorUnresolvedQuestionWorkflowTest {

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    static class Config {
        @Bean
        JdbcTemplate jdbcTemplate() {
            var ds = new JdbcDataSource();
            ds.setURL("jdbc:h2:mem:tuq_workflow_" + System.nanoTime() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
            ds.setUser("sa");
            ds.setPassword("");
            return new JdbcTemplate(ds);
        }

        @Bean
        UnresolvedQuestionNotificationBroker notificationBroker() {
            return new UnresolvedQuestionNotificationBroker();
        }

        @Bean
        TutorUnresolvedQuestionService unresolvedQuestionService(JdbcTemplate db, UnresolvedQuestionNotificationBroker broker) {
            return new TutorUnresolvedQuestionService(db, broker);
        }

        @Bean
        TutorUnresolvedQuestionController studentController(TutorUnresolvedQuestionService service,
                                                            UnresolvedQuestionNotificationBroker broker) {
            return new TutorUnresolvedQuestionController(service, broker);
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

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private JdbcTemplate db;

    @Autowired
    private UnresolvedQuestionNotificationBroker broker;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac).apply(springSecurity()).build();
        db.execute("DROP TABLE IF EXISTS tutor_unresolved_question");
        db.execute("DROP TABLE IF EXISTS ai_session");
        db.execute("DROP TABLE IF EXISTS sys_user");
        db.execute("CREATE TABLE sys_user (id BIGINT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(60) NOT NULL, display_name VARCHAR(80) NOT NULL, role VARCHAR(20) NOT NULL)");
        db.execute("CREATE TABLE ai_session (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, title VARCHAR(120) NOT NULL)");

        try (var in = getClass().getResourceAsStream("/db/migration/V19__tutor_unresolved_questions.sql")) {
            assertThat(in).isNotNull();
            String ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci", "");
            db.execute(ddl);
        }

        db.update("INSERT INTO sys_user (id, username, display_name, role) VALUES (11, 'student_a', '李同学', 'STUDENT')");
        db.update("INSERT INTO sys_user (id, username, display_name, role) VALUES (12, 'student_b', '周同学', 'STUDENT')");
        db.update("INSERT INTO sys_user (id, username, display_name, role) VALUES (1, 'teacher_admin', '王教师', 'ADMIN')");
        db.update("INSERT INTO ai_session (id, user_id, title) VALUES (101, 11, '架构困惑')");
    }

    @Test
    void enforcesAnonymousAndRoleBoundariesOnAllEndpoints() throws Exception {
        mockMvc.perform(get("/api/tutor/unresolved-questions/mine")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/tutor/unresolved-questions/unread-count")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/unresolved-questions")).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/tutor/unresolved-questions/mine").with(user("1").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/tutor/unresolved-questions").with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"管理员不能以学生身份转交\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/unresolved-questions").with(user("11").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/unresolved-questions/1/reply").with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"replyContent\":\"越权回复内容\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void executesFullEscalationDeduplicationIsolationReplyPushAndReadLoop() throws Exception {
        // 1. 学生提交转交问题（验证提示词标记清理 & 201 Created）
        String body = """
                {
                  "questionText": "微服务拆分时如何界定限界上下文？",
                  "sessionId": 101,
                  "messageId": 5001,
                  "aiFallbackAnswer": "[GROUNDED_ANSWER_V3] 课程图谱暂无直接三元组，建议结合业务高内聚低耦合划分。",
                  "knowledgePointHint": "软件架构"
                }
                """;
        var createRes = mockMvc.perform(post("/api/tutor/unresolved-questions")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andReturn();

        JsonNode created = JSON.readTree(createRes.getResponse().getContentAsString());
        long questionId = created.path("id").asLong();
        assertThat(created.path("aiFallbackAnswer").asText()).doesNotContain("[GROUNDED_ANSWER_V3]");

        // 2. 同 messageId 幂等防重（返回 200 且 duplicate = true，不产生重复工单）
        mockMvc.perform(post("/api/tutor/unresolved-questions")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(questionId))
                .andExpect(jsonPath("$.duplicate").value(true));

        // 3. 跨学生数据隔离：学生 B 看不到学生 A 的问题，也不能标记已读或挂载学生 A 会话
        mockMvc.perform(get("/api/tutor/unresolved-questions/mine").with(user("12").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(patch("/api/tutor/unresolved-questions/" + questionId + "/read").with(user("12").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/tutor/unresolved-questions").with(user("12").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"尝试借用他人会话\",\"sessionId\":101}"))
                .andExpect(status().isNotFound());

        // 4. 订阅学生 A 的实时 SSE 推送通道（同时验证 MockMvc SSE endpoint 返回 200 async）
        RecordingSseEmitter spyEmitter = new RecordingSseEmitter();
        broker.registerEmitter(11L, spyEmitter);
        mockMvc.perform(get("/api/tutor/unresolved-questions/stream").with(user("11").roles("STUDENT")))
                .andExpect(request().asyncStarted())
                .andExpect(status().isOk());

        // 5. 管理员查看列表并回复解决，校验未读数增加与实时推送事件
        mockMvc.perform(get("/api/admin/unresolved-questions?status=PENDING").with(user("1").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.resolvedCount").value(0))
                .andExpect(jsonPath("$.items[0].studentDisplayName").value("李同学"));

        mockMvc.perform(post("/api/admin/unresolved-questions/" + questionId + "/reply")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"replyContent\":\"围绕核心领域事件与业务边界划分限界上下文，保持单一数据源。\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.teacherName").value("王教师"));

        assertThat(spyEmitter.sentPayloads).anyMatch(text ->
                text.contains("teacher-reply") && text.contains("限界上下文"));

        mockMvc.perform(get("/api/tutor/unresolved-questions/unread-count").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));

        // 6. 学生标记已读，未读数清零
        mockMvc.perform(patch("/api/tutor/unresolved-questions/" + questionId + "/read").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.studentRead").value(true));

        mockMvc.perform(get("/api/tutor/unresolved-questions/unread-count").with(user("11").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void triageFiltersChitchatMatchesResolvedRepliesWithoutLeakingStudentIdentityAndEscalatesNovelQuestions() throws Exception {
        // 1. 角色与匿名边界
        mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"微服务限界上下文怎么划分？\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"微服务限界上下文怎么划分？\"}"))
                .andExpect(status().isForbidden());

        // 2. 寒暄/无效短输入不进教师待办队列
        mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"谢谢老师！\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SKIPPED_CHITCHAT"))
                .andExpect(jsonPath("$.ticket").doesNotExist());
        mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"你好呀\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("SKIPPED_CHITCHAT"))
                .andExpect(jsonPath("$.ticket").doesNotExist());

        // 3. 首次出现的学科问题自动提交给教师（不保存 AI 保守回答）
        var escalatedRes = mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .with(user("11").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "questionText": "领域事件与集成事件该如何选型？",
                                  "sessionId": 101,
                                  "messageId": 6001,
                                  "knowledgePointHint": "领域建模"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.outcome").value("ESCALATED"))
                .andExpect(jsonPath("$.ticket.status").value("PENDING"))
                .andExpect(jsonPath("$.ticket.aiFallbackAnswer").doesNotExist())
                .andReturn();
        long questionId = JSON.readTree(escalatedRes.getResponse().getContentAsString()).path("ticket").path("id").asLong();

        // 4. 任课教师解答
        mockMvc.perform(post("/api/admin/unresolved-questions/" + questionId + "/reply")
                        .with(user("1").roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"replyContent\":\"领域事件面向同一限界上下文内部解耦，集成事件用于跨服务异步通知。\"}"))
                .andExpect(status().isOk());

        // 5. 另一位学生提出等价问法时直接命中教师既往解答库，不新建待办工单且不泄露原提问学生身份
        var matchedRes = mockMvc.perform(post("/api/tutor/unresolved-questions/triage")
                        .with(user("12").roles("STUDENT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionText\":\"领域事件和集成事件有何区别？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("MATCHED_RESOLVED"))
                .andExpect(jsonPath("$.ticket").doesNotExist())
                .andExpect(jsonPath("$.matchedAnswer.teacherName").value("王教师"))
                .andExpect(jsonPath("$.matchedAnswer.teacherReply").value("领域事件面向同一限界上下文内部解耦，集成事件用于跨服务异步通知。"))
                .andReturn();

        String matchedJson = matchedRes.getResponse().getContentAsString();
        assertThat(matchedJson).doesNotContain("student_a", "李同学", "\"studentId\":11", "101");
        mockMvc.perform(get("/api/admin/unresolved-questions?status=PENDING").with(user("1").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(0));
    }

    private static final class RecordingSseEmitter extends SseEmitter {
        final List<String> sentPayloads = new CopyOnWriteArrayList<>();

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            StringBuilder combined = new StringBuilder();
            for (var part : builder.build()) {
                if (part.getData() instanceof String s) {
                    combined.append(s);
                } else if (part.getData() != null) {
                    combined.append(JSON.writeValueAsString(part.getData()));
                }
            }
            sentPayloads.add(combined.toString());
        }
    }
}
