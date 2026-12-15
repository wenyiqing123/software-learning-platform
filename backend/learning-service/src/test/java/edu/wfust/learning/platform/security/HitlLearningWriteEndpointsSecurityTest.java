package edu.wfust.learning.platform.security;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.platform.config.ApiExceptionHandler;
import edu.wfust.learning.platform.config.SecurityConfig;
import edu.wfust.learning.platform.config.TraceIdFilter;
import edu.wfust.learning.platform.flashcard.FlashcardController;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.quiz.SpacedReviewController;
import edu.wfust.learning.platform.quiz.SpacedReviewService;
import edu.wfust.learning.platform.studyplan.StudyPlanController;
import edu.wfust.learning.platform.studyplan.StudyPlanService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 验证面向 HITL 行动执行的学生端写接口严格隔离：匿名 401、管理员 403、学生 200 及入参校验 400。
 */
@SpringJUnitConfig(HitlLearningWriteEndpointsSecurityTest.TestConfig.class)
@WebAppConfiguration
class HitlLearningWriteEndpointsSecurityTest {

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, TraceIdFilter.class, ApiExceptionHandler.class})
    static class TestConfig {
        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter() {
            JwtService jwt = mock(JwtService.class);
            TokenRevocationService revocation = mock(TokenRevocationService.class);

            Claims studentClaims = Jwts.claims().subject("101").add("role", "STUDENT").build();
            Claims adminClaims = Jwts.claims().subject("1").add("role", "ADMIN").build();
            when(jwt.parse("student-token")).thenReturn(studentClaims);
            when(jwt.parse("admin-token")).thenReturn(adminClaims);
            return new JwtAuthenticationFilter(jwt, revocation);
        }

        @Bean
        FlashcardService flashcardService() {
            return mock(FlashcardService.class);
        }

        @Bean
        StudyPlanService studyPlanService() {
            return mock(StudyPlanService.class);
        }

        @Bean
        SpacedReviewService spacedReviewService() {
            return mock(SpacedReviewService.class);
        }

        @Bean
        FlashcardController flashcardController(FlashcardService service) {
            return new FlashcardController(service);
        }

        @Bean
        StudyPlanController studyPlanController(StudyPlanService service) {
            return new StudyPlanController(service);
        }

        @Bean
        SpacedReviewController spacedReviewController(SpacedReviewService service) {
            return new SpacedReviewController(service);
        }
    }

    @Autowired
    private WebApplicationContext wac;
    @Autowired
    private TraceIdFilter traceIdFilter;
    @Autowired
    private FlashcardService flashcardService;
    @Autowired
    private StudyPlanService studyPlanService;
    @Autowired
    private SpacedReviewService spacedReviewService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .addFilters(traceIdFilter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void enforcesStudentOnlyAccessAcrossAllHitlWriteEndpoints() throws Exception {
        for (String path : List.of(
                "/api/flashcards/12/queue",
                "/api/study-plans/today/items",
                "/api/spaced-reviews/35/prioritize")) {
            mockMvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"type\":\"PRACTICE\",\"knowledgePointId\":12}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value(ErrorCodes.UNAUTHORIZED));

            mockMvc.perform(post(path)
                            .header("Authorization", "Bearer admin-token")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"type\":\"PRACTICE\",\"knowledgePointId\":12}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(ErrorCodes.FORBIDDEN));
        }

        verifyNoInteractions(flashcardService, studyPlanService, spacedReviewService);
    }

    @Test
    void studentCanInvokeAllThreeEndpointsAndInvalidStudyPlanTypeIsRejected() throws Exception {
        when(flashcardService.enqueueForImmediateReview(101L, 12L)).thenReturn(
                new FlashcardService.FlashcardView(
                        12L, 3L, "软件工程", "需求工程", 31L, "数据流图", List.of(),
                        "数据流图", "数据流图", "描述系统数据流动", 52, 0, 0, 0,
                        true, LocalDateTime.of(2026, 12, 1, 10, 0), null));
        when(studyPlanService.addCustomItem(eq(101L), any())).thenReturn(
                new StudyPlanService.AddItemResult(
                        new StudyPlanService.PlanTaskView(9L, "PRACTICE", 51L, "DFD 命名练习", "数据流图",
                                10, "助教建议 · 巩固薄弱点", "PENDING", "/practice?questionId=51"),
                        false));
        when(spacedReviewService.prioritize(101L, 35L)).thenReturn(
                new SpacedReviewService.PrioritizeResult(
                        35L, 51L, "ACTIVE", LocalDateTime.of(2026, 12, 1, 10, 0), true));

        mockMvc.perform(post("/api/flashcards/12/queue")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.knowledgePointId").value(12))
                .andExpect(jsonPath("$.due").value(true));

        mockMvc.perform(post("/api/study-plans/today/items")
                        .header("Authorization", "Bearer student-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"PRACTICE\",\"knowledgePointId\":12,\"minutes\":15,\"reason\":\"巩固薄弱点\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.task.id").value(9))
                .andExpect(jsonPath("$.alreadyExists").value(false));

        mockMvc.perform(post("/api/study-plans/today/items")
                        .header("Authorization", "Bearer student-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"DROP_TABLE\",\"knowledgePointId\":12}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCodes.INVALID_INPUT));

        mockMvc.perform(post("/api/spaced-reviews/35/prioritize")
                        .header("Authorization", "Bearer student-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wrongQuestionId").value(35))
                .andExpect(jsonPath("$.dueNow").value(true));

        verify(flashcardService).enqueueForImmediateReview(101L, 12L);
        verify(studyPlanService).addCustomItem(eq(101L), any());
        verify(spacedReviewService).prioritize(101L, 35L);
    }
}
