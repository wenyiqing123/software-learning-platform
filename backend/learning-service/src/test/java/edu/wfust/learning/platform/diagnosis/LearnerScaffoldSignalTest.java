package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.LearningEventEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.evaluation.EvaluationService;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.EvaluationMapper;
import edu.wfust.learning.platform.mapper.FeynmanDiagnosisRecordMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.LearningEventMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.RecommendationSnapshotMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.messaging.KnowledgeMasteryConsumer;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import edu.wfust.learning.platform.quiz.QuizService;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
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
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * LAS-SRL 学情支架信号端点权限、单键 Redis ACL 约束、缓存命中与实时失效回归测试。
 */
@SpringJUnitConfig(LearnerScaffoldSignalTest.SecuritySliceConfig.class)
@WebAppConfiguration
class LearnerScaffoldSignalTest {
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-23T08:00:00Z"), ZoneOffset.UTC);

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @EnableMethodSecurity
    static class SecuritySliceConfig {
        @Bean
        CognitiveDiagnosisService cognitiveDiagnosisService() {
            CognitiveDiagnosisService svc = mock(CognitiveDiagnosisService.class);
            when(svc.learnerScaffoldSignal(eq(7L), any(), any()))
                    .thenReturn(new DiagnosisModels.LearnerScaffoldSignal(
                            "FOUNDATION_WEAK", "基础知识薄弱型", "RED",
                            "黑盒测试", 0.42, true,
                            List.of("边界值与等价类混淆"), true,
                            "HIGH_SUPPORT", "基于个人规则掌握度(42%)、先修未稳固与近期较高主观负荷自评"));
            return svc;
        }

        @Bean
        CognitiveDiagnosisController cognitiveDiagnosisController(CognitiveDiagnosisService service) {
            return new CognitiveDiagnosisController(service);
        }

        @Bean
        SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth
                            .requestMatchers("/api/admin/**").hasRole("ADMIN")
                            .anyRequest().authenticated())
                    .httpBasic(b -> b.disable())
                    .formLogin(f -> f.disable())
                    .exceptionHandling(e -> e
                            .authenticationEntryPoint((req, resp, ex) -> resp.setStatus(401))
                            .accessDeniedHandler((req, resp, ex) -> resp.setStatus(403)))
                    .build();
        }
    }

    @Test
    void enforcesStudentOnlyAuthorizationForScaffoldSignalEndpoint(WebApplicationContext ctx) throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx).apply(springSecurity()).build();
        mvc.perform(get("/api/diagnosis/learner-scaffold-signal"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/diagnosis/learner-scaffold-signal").with(user("1").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/diagnosis/learner-scaffold-signal")
                        .param("focusEntity", "黑盒测试")
                        .with(user("7").roles("STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.autonomyLevel").value("RED"))
                .andExpect(jsonPath("$.recentHighLoadAlert").value(true))
                .andExpect(jsonPath("$.recommendedHintIntensity").value("HIGH_SUPPORT"))
                .andExpect(jsonPath("$.recentMisconceptionTags[0]").value("边界值与等价类混淆"));
    }

    @Test
    void cachesSingleRedisKeyWith120sTtlProjectsFocusEntityAndExcludesAnswers() {
        CourseMapper courseMapper = mock(CourseMapper.class);
        KnowledgePointMapper pointMapper = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper masteryMapper = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongMapper = mock(WrongQuestionMapper.class);
        CognitiveDiagnosisMapper diagnosisMapper = mock(CognitiveDiagnosisMapper.class);
        WrongQuestionAnalysisMapper analysisMapper = mock(WrongQuestionAnalysisMapper.class);
        EvaluationMapper evalMapper = mock(EvaluationMapper.class);

        CourseEntity course = new CourseEntity();
        course.setId(1L);
        course.setName("软件工程");
        course.setEnabled(true);
        when(courseMapper.selectOne(any())).thenReturn(course);

        KnowledgePointEntity kp1 = new KnowledgePointEntity();
        kp1.setId(10L); kp1.setCourseId(1L); kp1.setName("需求分析"); kp1.setGraphEntity("需求分析"); kp1.setEnabled(true); kp1.setSortOrder(1);
        KnowledgePointEntity kp2 = new KnowledgePointEntity();
        kp2.setId(11L); kp2.setCourseId(1L); kp2.setName("黑盒测试"); kp2.setGraphEntity("黑盒测试"); kp2.setEnabled(true); kp2.setSortOrder(2);
        kp2.setPrerequisitesJson("[10]");
        when(pointMapper.selectList(any())).thenReturn(List.of(kp1, kp2));

        KnowledgeMasteryEntity m1 = new KnowledgeMasteryEntity();
        m1.setUserId(42L); m1.setKnowledgePointId(10L); m1.setMasteryScore(new BigDecimal("40")); m1.setPeakMastery(new BigDecimal("40")); m1.setAttemptCount(2);
        when(masteryMapper.selectList(any())).thenReturn(List.of(m1));
        when(diagnosisMapper.difficultyAttemptsByUser(42L, 1L)).thenReturn(List.of());
        when(diagnosisMapper.latestFeynmanByUser(42L, 1L)).thenReturn(List.of());
        when(wrongMapper.countByKnowledgePoint(42L)).thenReturn(List.of());
        when(diagnosisMapper.highDifficultyErrorsByUser(42L, 1L)).thenReturn(List.of());
        when(diagnosisMapper.sectionResourcesByCourse(eq(1L), eq(42L))).thenReturn(List.of());
        when(diagnosisMapper.flashcardStatesByUser(eq(42L), eq(1L), any())).thenReturn(List.of());

        when(analysisMapper.findRecentUnmasteredErrorTypes(42L, 1L)).thenReturn(List.of(
                new WrongQuestionAnalysisMapper.ErrorTypeCount("边界值与等价类混淆", 3L),
                new WrongQuestionAnalysisMapper.ErrorTypeCount("概念边界误解", 2L),
                new WrongQuestionAnalysisMapper.ErrorTypeCount("第三个应被截断", 1L)
        ));
        var completedEval = new EvaluationMapper.SessionRow(
                99L, 42L, "RANKED", "T1", "A→B", null, "v1",
                LocalDateTime.now(FIXED_CLOCK).minusMinutes(5), LocalDateTime.now(FIXED_CLOCK).minusMinutes(5),
                LocalDateTime.now(FIXED_CLOCK), 300, 5, "[CL3D:ICL=3,ECL=6,GCL=4] 感觉有点吃力");
        when(evalMapper.listOwned(42L)).thenReturn(List.of(completedEval));

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:diag:scaffold:42")).thenReturn(null);
        RedisCacheClient cacheClient = new RedisCacheClient(redis, JSON, true);

        CognitiveDiagnosisService service = new CognitiveDiagnosisService(
                courseMapper, pointMapper, masteryMapper, wrongMapper, diagnosisMapper,
                mock(FeynmanDiagnosisRecordMapper.class), mock(CognitiveDiagnosisCycleMapper.class),
                mock(AiLearningGuidanceClient.class), redis, JSON, FIXED_CLOCK,
                cacheClient, analysisMapper, null, evalMapper
        );

        var signal = service.learnerScaffoldSignal(42L, "黑盒测试", null);
        assertThat(signal.autonomyLevel()).isEqualTo("RED");
        assertThat(signal.prerequisiteBlocked()).isTrue();
        assertThat(signal.recentHighLoadAlert()).isTrue();
        assertThat(signal.recentMisconceptionTags()).containsExactly("边界值与等价类混淆", "概念边界误解");
        assertThat(signal.recommendedHintIntensity()).isEqualTo("HIGH_SUPPORT");
        assertThat(signal.signalBasis()).doesNotContain("AI 预测", "生理", "answer_json");

        verify(valueOps).get("slp:diag:scaffold:42");
        verify(valueOps).set(eq("slp:diag:scaffold:42"), anyString(), eq(Duration.ofSeconds(120)));
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForSet();
        verify(redis, never()).opsForZSet();
    }

    @Test
    void invalidatesScaffoldSignalKeyOnQuizFeynmanMasteryConsumerAndEvaluationComplete() throws Exception {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        RedisCacheClient cacheClient = new RedisCacheClient(redis, JSON, true);

        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<RedisCacheClient> cacheProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(cacheProvider.getIfAvailable()).thenReturn(cacheClient);

        // 1. QuizService.submit
        QuizQuestionMapper qm = mock(QuizQuestionMapper.class);
        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(5L); q.setCourseId(1L); q.setKnowledgePointId(10L); q.setQuestionType("SINGLE");
        q.setEnabled(true); q.setOptionsJson("[{\"key\":\"A\",\"text\":\"正确\"}]"); q.setAnswerJson("[\"A\"]");
        when(qm.selectOne(any())).thenReturn(q);
        QuizAttemptMapper am = mock(QuizAttemptMapper.class);
        QuizService quizService = new QuizService(
                qm, am, mock(WrongQuestionMapper.class), mock(KnowledgePointMapper.class),
                JSON, mock(LearningEventPublisher.class), null, null, cacheProvider, null, null);
        quizService.submit(7L, 5L, List.of("A"));

        // 2. KnowledgeMasteryConsumer.consume
        LearningEventMapper eventMapper = mock(LearningEventMapper.class);
        LearningEventEntity ev = new LearningEventEntity();
        ev.setId(1L);
        when(eventMapper.findByEventId(anyString())).thenReturn(ev);
        KnowledgeMasteryConsumer consumerWithRedis = new KnowledgeMasteryConsumer(
                JSON, eventMapper, mock(KnowledgeMasteryMapper.class), redis, mock(RecommendationSnapshotMapper.class));
        consumerWithRedis.consume("{\"eventId\":\"" + UUID.randomUUID() + "\",\"userId\":7,\"knowledgePointId\":10,\"correct\":true,\"attemptId\":1}");

        // 3. CognitiveDiagnosisService.recordFeynman
        CourseMapper cm = mock(CourseMapper.class);
        CourseEntity course = new CourseEntity(); course.setId(1L); course.setEnabled(true);
        when(cm.selectById(1L)).thenReturn(course);
        KnowledgePointMapper pm = mock(KnowledgePointMapper.class);
        KnowledgePointEntity kp = new KnowledgePointEntity(); kp.setId(10L); kp.setCourseId(1L); kp.setName("黑盒测试"); kp.setEnabled(true);
        when(pm.selectById(10L)).thenReturn(kp);
        CognitiveDiagnosisService diagService = new CognitiveDiagnosisService(
                cm, pm, mock(KnowledgeMasteryMapper.class), mock(WrongQuestionMapper.class),
                mock(CognitiveDiagnosisMapper.class), mock(FeynmanDiagnosisRecordMapper.class),
                mock(CognitiveDiagnosisCycleMapper.class), mock(AiLearningGuidanceClient.class),
                redis, JSON, FIXED_CLOCK, cacheClient, null, null, null);
        diagService.recordFeynman(7L, new DiagnosisModels.FeynmanRecordRequest(10L, "黑盒测试", 1L, 3, 1, 0));

        // 4. EvaluationService.complete
        EvaluationMapper evalMapper = mock(EvaluationMapper.class);
        LocalDateTime now = LocalDateTime.now(FIXED_CLOCK);
        EvaluationMapper.SessionRow session = new EvaluationMapper.SessionRow(
                55L, 7L, "RANKED", "T1", "A→B", null, "v1",
                now.minusSeconds(120), now.minusSeconds(120), null, null, null, null);
        when(evalMapper.findSession(7L, 55L)).thenReturn(session);
        EvaluationService evalService = new EvaluationService(evalMapper, JSON, FIXED_CLOCK, null, null, null, cacheProvider);
        evalService.complete(7L, 55L, new EvaluationService.CompleteRequest(120, 8, "较难", 5, 6, 3));

        verify(redis, times(4)).delete("slp:diag:scaffold:7");
        verify(redis, atLeastOnce()).delete("slp:diag:scaffold:7");
    }
}
