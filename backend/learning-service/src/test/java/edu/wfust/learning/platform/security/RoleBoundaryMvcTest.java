package edu.wfust.learning.platform.security;

import edu.wfust.learning.platform.course.CourseController;
import edu.wfust.learning.platform.dashboard.TeachingDashboardController;
import edu.wfust.learning.platform.dashboard.TeachingDashboardService;
import edu.wfust.learning.platform.experiment.*;
import edu.wfust.learning.platform.mapper.AiExperimentMapper;
import edu.wfust.learning.platform.experimenttask.ExperimentTaskService;
import edu.wfust.learning.platform.flashcard.FlashcardController;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.microcourse.MicroLessonController;
import edu.wfust.learning.platform.microcourse.MicroLessonService;
import edu.wfust.learning.platform.microcourse.PublishedMicroLessonController;
import edu.wfust.learning.platform.practice.AdaptivePracticeController;
import edu.wfust.learning.platform.practice.AdaptivePracticeService;
import edu.wfust.learning.platform.questionbank.QuestionBankController;
import edu.wfust.learning.platform.questionbank.QuestionBankService;
import edu.wfust.learning.platform.quiz.QuizDiagnosisController;
import edu.wfust.learning.platform.quiz.QuizDiagnosisService;
import edu.wfust.learning.platform.report.LearningReportController;
import edu.wfust.learning.platform.report.LearningReportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(RoleBoundaryMvcTest.Config.class)
@WebAppConfiguration
public class RoleBoundaryMvcTest {

    @Configuration
    @EnableWebMvc
    @EnableMethodSecurity
    @EnableWebSecurity
    static class Config {
        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                    .build();
        }

        @Bean
        ObjectMapper objectMapper() {
            return JsonMapper.builder().build();
        }

        @Bean
        AiExperimentMapper aiExperimentMapper() {
            return mock(AiExperimentMapper.class);
        }

        @Bean
        AiComparisonClient aiComparisonClient() {
            return mock(AiComparisonClient.class);
        }

        @Bean
        ExperimentMetrics experimentMetrics() {
            return mock(ExperimentMetrics.class);
        }

        @Bean
        ExperimentTaskService experimentTaskService() {
            return mock(ExperimentTaskService.class);
        }

        @Bean
        ExperimentExport experimentExport() {
            return mock(ExperimentExport.class);
        }

        @Bean
        AdaptivePracticeService adaptivePracticeService() {
            return mock(AdaptivePracticeService.class);
        }

        @Bean
        MicroLessonService microLessonService() {
            return mock(MicroLessonService.class);
        }

        @Bean
        AiExperimentController aiExperimentController(AiExperimentMapper mapper, ObjectMapper json,
                                                     AiComparisonClient ai, ExperimentMetrics metrics,
                                                     ExperimentTaskService taskService, ExperimentExport exporter) {
            return new AiExperimentController(mapper, json, ai, metrics, taskService, exporter);
        }

        @Bean
        AdaptivePracticeController adaptivePracticeController(AdaptivePracticeService service) {
            return new AdaptivePracticeController(service);
        }

        @Bean
        PublishedMicroLessonController publishedMicroLessonController(MicroLessonService service) {
            return new PublishedMicroLessonController(service);
        }

        @Bean
        FlashcardService flashcardService() {
            return mock(FlashcardService.class);
        }

        @Bean
        FlashcardController flashcardController(FlashcardService service) {
            return new FlashcardController(service);
        }

        @Bean
        TeachingDashboardService teachingDashboardService() {
            return mock(TeachingDashboardService.class);
        }

        @Bean
        TeachingDashboardController teachingDashboardController(TeachingDashboardService service) {
            return new TeachingDashboardController(service);
        }

        @Bean
        MicroLessonController microLessonController(MicroLessonService service) {
            return new MicroLessonController(service);
        }

        @Bean
        QuestionBankService questionBankService() {
            return mock(QuestionBankService.class);
        }

        @Bean
        QuestionBankController questionBankController(QuestionBankService service) {
            return new QuestionBankController(service);
        }

        @Bean
        QuizDiagnosisService quizDiagnosisService() {
            return mock(QuizDiagnosisService.class);
        }

        @Bean
        QuizDiagnosisController quizDiagnosisController(QuizDiagnosisService service) {
            return new QuizDiagnosisController(service);
        }

        @Bean
        CourseController courseController() {
            return new CourseController(
                    mock(CourseMapper.class),
                    mock(KnowledgePointMapper.class),
                    mock(KnowledgeMasteryMapper.class)
            );
        }

        @Bean
        LearningReportService learningReportService() {
            return mock(LearningReportService.class);
        }

        @Bean
        LearningReportController learningReportController(LearningReportService service) {
            return new LearningReportController(service);
        }
    }

    @Autowired
    private WebApplicationContext wac;

    @Autowired
    private AiExperimentMapper experimentMapper;

    @Autowired
    private AdaptivePracticeService adaptivePracticeServiceProxy;

    @Autowired
    private MicroLessonService microLessonServiceProxy;

    @Autowired
    private FlashcardService flashcardServiceProxy;

    @Autowired
    private LearningReportService learningReportServiceProxy;

    private AdaptivePracticeService adaptivePracticeService;
    private MicroLessonService microLessonService;
    private FlashcardService flashcardService;
    private LearningReportService learningReportService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(wac)
                .apply(springSecurity())
                .build();
        adaptivePracticeService = AopTestUtils.getUltimateTargetObject(adaptivePracticeServiceProxy);
        microLessonService = AopTestUtils.getUltimateTargetObject(microLessonServiceProxy);
        flashcardService = AopTestUtils.getUltimateTargetObject(flashcardServiceProxy);
        learningReportService = AopTestUtils.getUltimateTargetObject(learningReportServiceProxy);
        reset(experimentMapper, adaptivePracticeService, microLessonService, flashcardService, learningReportService);
    }

    @Test
    void adminCanReadExperimentsHistory() throws Exception {
        doReturn(List.of()).when(experimentMapper).selectList(any());
        mockMvc.perform(get("/api/experiments").with(user("3").roles("ADMIN")))
                .andExpect(status().isOk());
        verify(experimentMapper).selectList(any());
    }

    @Test
    void studentCannotReadExperimentsHistory() throws Exception {
        mockMvc.perform(get("/api/experiments").with(user("1").roles("STUDENT")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(experimentMapper);
    }

    @Test
    void studentCanReadAdaptivePractice() throws Exception {
        doReturn(List.of()).when(adaptivePracticeService).recommend(eq(1L), any(), anyInt());
        mockMvc.perform(get("/api/adaptive-practice").with(user("1").roles("STUDENT")))
                .andExpect(status().isOk());
        verify(adaptivePracticeService).recommend(eq(1L), any(), anyInt());
    }

    @Test
    void adminCannotReadAdaptivePractice() throws Exception {
        mockMvc.perform(get("/api/adaptive-practice").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(adaptivePracticeService);
    }

    @Test
    void studentCanReadPublishedMicroLesson() throws Exception {
        var draft = mock(MicroLessonService.DraftView.class);
        doReturn(draft).when(microLessonService).published(1L, 1L);
        mockMvc.perform(get("/api/courses/1/study/sections/1/micro-lesson").with(user("1").roles("STUDENT")))
                .andExpect(status().isOk());
        verify(microLessonService).published(1L, 1L);
    }

    @Test
    void adminCannotReadPublishedMicroLesson() throws Exception {
        mockMvc.perform(get("/api/courses/1/study/sections/1/micro-lesson").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(microLessonService);
    }

    @Test
    void studentCanAccessFlashcardsAndAdminIsForbidden() throws Exception {
        doReturn(List.of()).when(flashcardService).list(1L, null, false);
        mockMvc.perform(get("/api/flashcards").with(user("1").roles("STUDENT")))
                .andExpect(status().isOk());
        verify(flashcardService).list(1L, null, false);

        mockMvc.perform(get("/api/flashcards").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminOnlyControllersRejectStudentRequestsAndStudentOnlyEndpointsRejectAdminRequests() throws Exception {
        mockMvc.perform(get("/api/admin/teaching-dashboard").with(user("1").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/teaching-dashboard").with(user("3").roles("ADMIN")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/micro-lessons").with(user("1").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/micro-lessons").with(user("3").roles("ADMIN")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/question-bank/versions").with(user("1").roles("STUDENT")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/question-bank/versions").with(user("3").roles("ADMIN")))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/knowledge/points").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/knowledge/points").with(user("1").roles("STUDENT")))
                .andExpect(status().isOk());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/quizzes/1/diagnosis")
                        .with(user("3").roles("ADMIN"))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"selected\":[\"A\"]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/quizzes/1/diagnosis")
                        .with(user("1").roles("STUDENT"))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"selected\":[\"A\"]}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/reports/portfolio").with(user("3").roles("ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(learningReportService);
        mockMvc.perform(get("/api/reports/portfolio").with(user("1").roles("STUDENT")))
                .andExpect(status().isOk());
        verify(learningReportService).portfolio(1L, 7, null);
    }
}
