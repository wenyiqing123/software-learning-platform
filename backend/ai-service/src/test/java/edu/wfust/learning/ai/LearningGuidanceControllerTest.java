package edu.wfust.learning.ai;

import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LearningGuidanceControllerTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private LearningGuidanceService service;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(GuidanceTestConfig.class);
        context.refresh();
        service = context.getBean(LearningGuidanceService.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void enforcesStudentOnlyAccessAndValidatesPayload() throws Exception {
        String validBody = """
                {
                  "profileLabel": "基础知识薄弱型",
                  "profileReason": "先修 需求分析 偏弱",
                  "steps": [
                    {
                      "knowledgePoint": "需求分析",
                      "graphEntity": "需求分析",
                      "masteryPercent": 35.0,
                      "roleLabel": "补齐共享先修",
                      "prerequisites": [],
                      "recommendedResource": "课程阅读小节",
                      "estimatedMinutes": 20
                    }
                  ],
                  "weakSummary": ["需求分析 (35%)"]
                }
                """;

        mvc.perform(post("/api/ai/learning-guidance")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/api/ai/learning-guidance")
                        .header("Authorization", "Bearer admin-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isForbidden());

        verifyNoInteractions(service);

        mvc.perform(post("/api/ai/learning-guidance")
                        .header("Authorization", "Bearer student-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"profileLabel\":\"\",\"steps\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_AI_REQUEST"));

        verifyNoInteractions(service);

        when(service.generate(any())).thenReturn(new LearningGuidanceResponse(
                "建议先打牢需求分析再进阶数据流图。",
                List.of(new LearningGuidanceResponse.StepAdvice("需求分析", "明确需求边界", "完成课程小节与专项练习")),
                "完成后请点击再诊断巩固闭环。",
                "LLM_GROUNDED",
                List.of("需求分析 — 输出 — 软件需求规格说明书")
        ));

        mvc.perform(post("/api/ai/learning-guidance")
                        .header("Authorization", "Bearer student-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("LLM_GROUNDED"))
                .andExpect(jsonPath("$.stepAdvice[0].knowledgePoint").value("需求分析"))
                .andExpect(jsonPath("$.evidenceHighlights[0]").value("需求分析 — 输出 — 软件需求规格说明书"));
    }

    @EnableWebSecurity
    @EnableWebMvc
    @Import(AiSecurityConfig.class)
    static class GuidanceTestConfig {
        @Bean
        AiJwtService guidanceTestJwtService() {
            AiJwtService jwt = mock(AiJwtService.class);
            when(jwt.parse("student-token")).thenReturn(
                    Jwts.claims().subject("9").add("role", "STUDENT").build());
            when(jwt.parse("admin-token")).thenReturn(
                    Jwts.claims().subject("1").add("role", "ADMIN").build());
            return jwt;
        }

        @Bean
        AiJwtFilter guidanceTestJwtFilter(AiJwtService jwtService) {
            return new AiJwtFilter(jwtService);
        }

        @Bean
        LearningGuidanceService guidanceTestService() {
            return mock(LearningGuidanceService.class);
        }

        @Bean
        LearningGuidanceController guidanceTestController(LearningGuidanceService service) {
            return new LearningGuidanceController(service);
        }

        @Bean
        AiExceptionHandler guidanceTestExceptionHandler() {
            return new AiExceptionHandler();
        }
    }
}
