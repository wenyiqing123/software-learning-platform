package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GuidanceResult;
import edu.wfust.learning.platform.entity.CognitiveDiagnosisCycleEntity;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.FeynmanDiagnosisRecordMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CognitiveDiagnosisServiceReliabilityTest {
    private static final Clock FIXED_CLOCK = Clock.fixed(
            Instant.parse("2026-12-08T10:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    @Test
    void learningPathwayAndStartNewCycleDoNotUseMethodLevelTransactional() throws Exception {
        var pathwayMethod = CognitiveDiagnosisService.class.getMethod(
                "learningPathway", long.class, Long.class, boolean.class, String.class);
        var startMethod = CognitiveDiagnosisService.class.getMethod(
                "startNewCycle", long.class, Long.class, String.class);
        assertThat(pathwayMethod.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(startMethod.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void unchangedGetLearningPathwaySkipsDbWriteTransactionAndDashboardBump() throws Exception {
        CourseMapper courseMapper = mock(CourseMapper.class);
        KnowledgePointMapper pointMapper = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper masteryMapper = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongQuestionMapper = mock(WrongQuestionMapper.class);
        CognitiveDiagnosisMapper diagnosisMapper = mock(CognitiveDiagnosisMapper.class);
        FeynmanDiagnosisRecordMapper feynmanRecordMapper = mock(FeynmanDiagnosisRecordMapper.class);
        CognitiveDiagnosisCycleMapper cycleMapper = mock(CognitiveDiagnosisCycleMapper.class);
        AiLearningGuidanceClient guidanceClient = mock(AiLearningGuidanceClient.class);
        RedisCacheClient cacheClient = mock(RedisCacheClient.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        CourseEntity course = new CourseEntity();
        course.setId(1L);
        course.setName("软件工程");
        course.setEnabled(true);
        when(courseMapper.selectById(1L)).thenReturn(course);

        KnowledgePointEntity kp = new KnowledgePointEntity();
        kp.setId(101L);
        kp.setCourseId(1L);
        kp.setName("需求分析");
        kp.setGraphEntity("需求分析");
        kp.setPrerequisitesJson("[]");
        kp.setEnabled(true);
        when(pointMapper.selectList(any())).thenReturn(List.of(kp));
        when(diagnosisMapper.difficultyAttemptsByUser(11L, 1L)).thenReturn(List.of());
        when(masteryMapper.selectList(any())).thenReturn(List.of());
        when(diagnosisMapper.latestFeynmanByUser(11L, 1L)).thenReturn(List.of());
        when(wrongQuestionMapper.countByKnowledgePoint(11L)).thenReturn(List.of());
        when(diagnosisMapper.highDifficultyErrorsByUser(11L, 1L)).thenReturn(List.of());
        when(diagnosisMapper.sectionResourcesByCourse(1L, 11L)).thenReturn(List.of());
        when(diagnosisMapper.flashcardStatesByUser(eq(11L), eq(1L), any())).thenReturn(List.of());

        GuidanceResult guidance = new GuidanceResult("总览", List.of(), "鼓励", "RULE_FALLBACK", List.of());
        List<DiagnosisModels.NodeState> states = CognitiveStateCalculator.computeStates(
                List.of(kp), java.util.Map.of(), java.util.Map.of(), java.util.Map.of(),
                java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), java.util.Map.of(), JSON, FIXED_CLOCK);
        var profile = LearnerProfileClassifier.classify(states);
        var planned = KnowledgePathPlanner.plan(states, profile);

        CognitiveDiagnosisCycleEntity existingActive = new CognitiveDiagnosisCycleEntity();
        existingActive.setId(77L);
        existingActive.setUserId(11L);
        existingActive.setCourseId(1L);
        existingActive.setStatus("ACTIVE");
        existingActive.setProfileType(profile.profileType());
        existingActive.setRecommendedPathJson(JSON.writeValueAsString(planned.steps()));
        existingActive.setGuidanceJson(JSON.writeValueAsString(guidance));
        existingActive.setCreatedAt(LocalDateTime.now(FIXED_CLOCK));

        when(cycleMapper.selectOne(any())).thenReturn(existingActive).thenReturn(null);

        var service = new CognitiveDiagnosisService(
                courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, mock(StringRedisTemplate.class),
                JSON, FIXED_CLOCK, cacheClient, (WrongQuestionAnalysisMapper) null, txTemplate);

        var res = service.learningPathway(11L, 1L, false, "Bearer tok");
        assertThat(res.activeCycle().cycleId()).isEqualTo(77L);
        verifyNoInteractions(guidanceClient, txManager, cacheClient);
        verify(cycleMapper, never()).updateById(any(CognitiveDiagnosisCycleEntity.class));
        verify(cycleMapper, never()).insert(any(CognitiveDiagnosisCycleEntity.class));
    }

    @Test
    void startNewCycleExecutesLlmBeforeShortTransactionAndDoesNotSupersedeWhenLlmFails() {
        CourseMapper courseMapper = mock(CourseMapper.class);
        KnowledgePointMapper pointMapper = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper masteryMapper = mock(KnowledgeMasteryMapper.class);
        WrongQuestionMapper wrongQuestionMapper = mock(WrongQuestionMapper.class);
        CognitiveDiagnosisMapper diagnosisMapper = mock(CognitiveDiagnosisMapper.class);
        FeynmanDiagnosisRecordMapper feynmanRecordMapper = mock(FeynmanDiagnosisRecordMapper.class);
        CognitiveDiagnosisCycleMapper cycleMapper = mock(CognitiveDiagnosisCycleMapper.class);
        AiLearningGuidanceClient guidanceClient = mock(AiLearningGuidanceClient.class);
        RedisCacheClient cacheClient = mock(RedisCacheClient.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        CourseEntity course = new CourseEntity();
        course.setId(1L);
        course.setName("软件工程");
        course.setEnabled(true);
        when(courseMapper.selectById(1L)).thenReturn(course);
        when(pointMapper.selectList(any())).thenReturn(List.of());
        when(diagnosisMapper.difficultyAttemptsByUser(11L, 1L)).thenReturn(List.of());
        when(masteryMapper.selectList(any())).thenReturn(List.of());
        when(diagnosisMapper.latestFeynmanByUser(11L, 1L)).thenReturn(List.of());
        when(wrongQuestionMapper.countByKnowledgePoint(11L)).thenReturn(List.of());
        when(diagnosisMapper.highDifficultyErrorsByUser(11L, 1L)).thenReturn(List.of());
        when(diagnosisMapper.sectionResourcesByCourse(1L, 11L)).thenReturn(List.of());
        when(diagnosisMapper.flashcardStatesByUser(eq(11L), eq(1L), any())).thenReturn(List.of());

        var service = new CognitiveDiagnosisService(
                courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, mock(StringRedisTemplate.class),
                JSON, FIXED_CLOCK, cacheClient, (WrongQuestionAnalysisMapper) null, txTemplate);

        // 1) LLM 抛出未预期异常时，绝不能提前把 ACTIVE 周期置为 SUPERSEDED
        doThrow(new IllegalStateException("unexpected failure"))
                .when(guidanceClient).generate(any(), any(), anyList(), anyList(), anyList());
        assertThatThrownBy(() -> service.startNewCycle(11L, 1L, "Bearer tok"))
                .isInstanceOf(IllegalStateException.class);
        verify(cycleMapper, never()).supersedeActiveCycles(11L, 1L);
        verifyNoInteractions(txManager);

        // 2) 正常流程：LLM 先执行，随后仅开一次短事务 supersede + insert + afterCommit bump
        List<String> events = new ArrayList<>();
        doAnswer(inv -> {
            events.add("llm.generate");
            return new GuidanceResult("总览", List.of(), "鼓励", "LLM_GROUNDED", List.of());
        }).when(guidanceClient).generate(any(), any(), anyList(), anyList(), anyList());
        when(txManager.getTransaction(any())).thenAnswer(inv -> {
            events.add("tx.begin");
            return new SimpleTransactionStatus();
        });
        when(cycleMapper.supersedeActiveCycles(11L, 1L)).thenAnswer(inv -> {
            events.add("db.supersede");
            return 1;
        });
        when(cycleMapper.insert(any(CognitiveDiagnosisCycleEntity.class))).thenAnswer(inv -> {
            events.add("db.insert");
            CognitiveDiagnosisCycleEntity e = inv.getArgument(0);
            e.setId(88L);
            return 1;
        });
        doAnswer(inv -> {
            events.add("cache.afterCommit");
            return null;
        }).when(cacheClient).runAfterCommit(any());
        doAnswer(inv -> {
            events.add("tx.commit");
            return null;
        }).when(txManager).commit(any());

        var result = service.startNewCycle(11L, 1L, "Bearer tok");
        assertThat(result.activeCycle().cycleId()).isEqualTo(88L);
        assertThat(events).containsExactly(
                "llm.generate", "tx.begin", "db.supersede", "db.insert", "cache.afterCommit", "tx.commit");
    }
}
