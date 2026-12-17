package edu.wfust.learning.aitests;

import edu.wfust.learning.ai.AiExceptionHandler;
import edu.wfust.learning.ai.agent.AdminAgentObservabilityController;
import edu.wfust.learning.ai.agent.AgentExecutionModels;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import edu.wfust.learning.ai.security.AiTokenRevocationChecker;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminAgentObservabilityControllerTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private AgentObservabilityStore store;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        store = context.getBean(AgentObservabilityStore.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void requiresAdminRoleAndReturnsSanitizedOverviewForAdminOnly() throws Exception {
        store.recordTutorRun("trace-obs-1", "8", "sess-8", "TUTOR_STREAM", "agentscope-v3",
                true, 210L, 420L, "SUCCESS",
                List.of(new AgentExecutionModels.AgentTraceStep(
                        "t1", "tool", "LearnerContextAnalyst", "get_student_mastery_map", "completed", "success", "读取", 40L)),
                List.of(),
                new edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteView(
                        "DIAGNOSIS_AND_PLAN", "学情诊断与学习规划", "RULE", 0.92, "命中诊断与规划规则",
                        List.of("LEARNER_CONTEXT", "GRAPH_EVIDENCE"), 8, 10, true, true, false),
                new edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView(
                        "plan-1", "目标摘要", "FULL_PLAN", "RULE", "COMPLETED", 210L, List.of()));
        store.recordHitlDecision("trace-obs-2", "8", "sess-8", "CREATE_FLASHCARD", "PENDING", "APPROVED", 35L);

        mvc.perform(get("/api/ai/admin/agent-observability/overview"))
                .andExpect(status().isUnauthorized());

        mvc.perform(get("/api/ai/admin/agent-observability/overview")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/ai/admin/agent-observability/overview?limit=2")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runtime.studioEnabled").value(false))
                .andExpect(jsonPath("$.runtime.studioStatus").value("DISABLED"))
                .andExpect(jsonPath("$.summary.totalRuns").value(1))
                .andExpect(jsonPath("$.summary.routedRuns").value(1))
                .andExpect(jsonPath("$.summary.prunedToolCallsTotal").value(8))
                .andExpect(jsonPath("$.summary.planRuns").value(1))
                .andExpect(jsonPath("$.intents[0].intent").value("DIAGNOSIS_AND_PLAN"))
                .andExpect(jsonPath("$.hitl.approvedCount").value(1))
                .andExpect(jsonPath("$.recentTraces.length()").value(2))
                .andExpect(jsonPath("$.recentTraces[1].routedIntent").value("DIAGNOSIS_AND_PLAN"))
                .andExpect(jsonPath("$.recentTraces[1].prunedToolCount").value(8))
                .andExpect(jsonPath("$.recentTraces[1].planStatus").value("COMPLETED"))
                .andExpect(content().string(not(containsString("[GROUNDED_ANSWER_V3]"))))
                .andExpect(content().string(not(containsString("系统提示词"))))
                .andExpect(content().string(not(containsString("answer_json"))));
    }

    @TestConfiguration
    @EnableWebSecurity
    @EnableWebMvc
    @Import({AiSecurityConfig.class, AiExceptionHandler.class, AdminAgentObservabilityController.class})
    static class TestConfig {
        @Bean
        AiJwtFilter adminObsJwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            when(jwt.parse("admin-jwt")).thenReturn(Jwts.claims().subject("1").add("role", "ADMIN").build());
            when(jwt.parse("student-jwt")).thenReturn(Jwts.claims().subject("8").add("role", "STUDENT").build());
            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            return new AiJwtFilter(jwt, checker, "internal-secret");
        }

        @Bean
        AgentObservabilityStore agentObservabilityStore() {
            return new AgentObservabilityStore();
        }
    }
}
