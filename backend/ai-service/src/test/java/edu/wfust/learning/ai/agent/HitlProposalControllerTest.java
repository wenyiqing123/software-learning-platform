package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiExceptionHandler;
import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlDecisionResponse;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import edu.wfust.learning.ai.security.AiTokenRevocationChecker;
import edu.wfust.learning.common.ErrorCodes;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HitlProposalControllerTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private HitlProposalService proposalService;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        proposalService = context.getBean(HitlProposalService.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void enforcesStudentSecurityBadProposalId400CrossUser403Expired410AndValidDecisions200() throws Exception {
        // 匿名 401
        mvc.perform(get("/api/ai/hitl/proposals")).andExpect(status().isUnauthorized());

        // ADMIN 403
        mvc.perform(get("/api/ai/hitl/proposals").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/hitl/proposals/hitl_123456/approve")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());

        // 非法提案 ID 拦截 400（防路径注入/旁路）
        mvc.perform(post("/api/ai/hitl/proposals/bad-id/approve")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCodes.INVALID_AI_REQUEST));
        verifyNoInteractions(proposalService);

        // 正常列表
        HitlProposalView pendingView = new HitlProposalView(
                "hitl_abc123", "s1", "CREATE_LEARNING_NOTE", "保存学习笔记",
                "propose_create_learning_note", "DFD 笔记", "摘要", Map.of(),
                List.of("title", "content"), "PENDING",
                "2026-12-15T00:00:00Z", "2026-12-15T00:15:00Z", 900L,
                "/notes?knowledgePointId=12", null, null, null, null);
        when(proposalService.listProposals("42", "s1")).thenReturn(List.of(pendingView));
        mvc.perform(get("/api/ai/hitl/proposals")
                        .param("sessionId", "s1")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].proposalId").value("hitl_abc123"))
                .andExpect(jsonPath("$[0].status").value("PENDING"));

        // 批准 200
        HitlProposalView approvedView = new HitlProposalView(
                "hitl_abc123", "s1", "CREATE_LEARNING_NOTE", "保存学习笔记",
                "propose_create_learning_note", "DFD 笔记", "摘要", Map.of(),
                List.of("title", "content"), "APPROVED",
                "2026-12-15T00:00:00Z", "2026-12-15T00:15:00Z", 0L,
                "/notes?knowledgePointId=12", "已保存", 501L, null, null);
        when(proposalService.approve(eq("42"), eq("hitl_abc123"), eq("Bearer student-jwt"), any()))
                .thenReturn(new HitlDecisionResponse(approvedView, false, true));
        mvc.perform(post("/api/ai/hitl/proposals/hitl_abc123/approve")
                        .header("Authorization", "Bearer student-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrides\":{\"title\":\"修订标题\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proposal.status").value("APPROVED"))
                .andExpect(jsonPath("$.memoryRecorded").value(true));

        // 跨学生 403 / 过期 410 错误透传
        when(proposalService.approve(eq("42"), eq("hitl_other_01"), any(), any()))
                .thenThrow(new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权操作其他学生的学习行动提案。", true));
        mvc.perform(post("/api/ai/hitl/proposals/hitl_other_01/approve")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());

        when(proposalService.reject(eq("42"), eq("hitl_expired_01"), any()))
                .thenThrow(new AiFailure(HttpStatus.GONE, "HITL_PROPOSAL_EXPIRED", "提案已过期。", true));
        mvc.perform(post("/api/ai/hitl/proposals/hitl_expired_01/reject")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isGone());
    }

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({AiSecurityConfig.class, AiExceptionHandler.class})
    static class TestConfig {
        @Bean
        AiJwtFilter jwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            var adminClaims = Jwts.claims().subject("1").add("role", "ADMIN").build();
            var studentClaims = Jwts.claims().subject("42").add("role", "STUDENT").build();
            when(jwt.parse("admin-jwt")).thenReturn(adminClaims);
            when(jwt.parse("student-jwt")).thenReturn(studentClaims);
            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            return new AiJwtFilter(jwt, checker, "");
        }

        @Bean
        HitlProposalService hitlProposalService() {
            return mock(HitlProposalService.class);
        }

        @Bean
        HitlProposalController hitlProposalController(HitlProposalService service) {
            return new HitlProposalController(service);
        }
    }
}
