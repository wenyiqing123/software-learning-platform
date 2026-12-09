package edu.wfust.learning.platform.quiz;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.QuizOptionDiagnosisMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionRemediationLogMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import edu.wfust.learning.platform.notes.LearningNotesMapper;
import edu.wfust.learning.platform.notes.LearningNotesService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WrongQuestionClosedLoopServiceTest {

    private final Clock fixedClock = Clock.fixed(Instant.parse("2026-12-07T02:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test
    void normalizeOptionsKey_sortsAndJoinsWithoutNulls() {
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(null)).isEmpty();
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(List.of())).isEmpty();
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(List.of("C", "A", "B"))).isEqualTo("A,B,C");
        assertThat(WrongQuestionClosedLoopService.truncate("a".repeat(200), 64)).hasSize(64);
    }

    @Test
    void verificationSatisfied_requiresOriginalPlusOneSimilarOrTwoDistinctSimilars() {
        WrongQuestionRemediationLogEntity originalOk = log(10L, "ORIGINAL_REDO", true);
        WrongQuestionRemediationLogEntity sim1Ok = log(11L, "SIMILAR_VARIANT", true);
        WrongQuestionRemediationLogEntity sim2Ok = log(12L, "SIMILAR_VARIANT", true);
        WrongQuestionRemediationLogEntity sim1Fail = log(11L, "SIMILAR_VARIANT", false);

        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk))).isFalse();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk, sim1Fail))).isFalse();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk, sim1Ok))).isTrue();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(sim1Ok, sim2Ok))).isTrue();
        assertThat(WrongQuestionClosedLoopService.countEffectiveVerifications(List.of(sim1Ok, sim1Ok, sim2Ok))).isEqualTo(2);
    }

    @Test
    void resolveRemediationStatus_transitionsCorrectly() {
        WrongQuestionEntity open = new WrongQuestionEntity();
        open.setStatus("UNMASTERED");

        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, false, List.of())).isEqualTo("PENDING");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, true, List.of())).isEqualTo("ANALYZED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, true, List.of(log(11L, "SIMILAR_VARIANT", true)))).isEqualTo("VERIFYING");

        WrongQuestionEntity mastered = new WrongQuestionEntity();
        mastered.setStatus("MASTERED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(mastered, false, List.of())).isEqualTo("MANUAL_MASTERED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(mastered, true,
                List.of(log(10L, "ORIGINAL_REDO", true), log(11L, "SIMILAR_VARIANT", true)))).isEqualTo("VERIFIED");
    }

    @Test
    void projectMasteryDelta_matchesKnowledgeMasteryMapperFormula() {
        assertThat(WrongQuestionClosedLoopService.projectMasteryDelta(null, true)).isEqualTo(100.0);
        assertThat(WrongQuestionClosedLoopService.projectMasteryDelta(null, false)).isEqualTo(0.0);

        KnowledgeMasteryEntity current = new KnowledgeMasteryEntity();
        current.setAttemptCount(3);
        current.setCorrectCount(2);
        current.setMasteryScore(new BigDecimal("66.67"));
        // (2 + 1) * 100.0 / 4 = 75.00; delta = 75.00 - 66.67 = 8.33
        assertThat(WrongQuestionClosedLoopService.projectMasteryDelta(current, true)).isEqualTo(8.33);
    }

    @Test
    void aiClientRuleFallback_producesStructuredDiagnosis() {
        var result = AiWrongQuestionClient.ruleFallback(
                List.of("A"),
                List.of("B"),
                "用例图关注参与者与功能边界。",
                List.of(new AiWrongQuestionClient.StaticDiagnosis("A", "混淆了前置条件与用例目标")),
                "UML 用例图",
                List.of(new AiWrongQuestionClient.TripleEvidence("UML用例图", "描述", "功能需求", 0.9))
        );
        assertThat(result.source()).isEqualTo("RULE_FALLBACK");
        assertThat(result.rootCause()).contains("A").contains("B");
        assertThat(result.relatedTriples()).hasSize(1);
        assertThat(result.remediationSteps()).isNotEmpty();
    }

    @Test
    void analyze_recoversFromConcurrentDuplicateKeyException() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        QuizAttemptMapper aMapper = mock(QuizAttemptMapper.class);
        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        WrongQuestionAnalysisMapper anaMapper = mock(WrongQuestionAnalysisMapper.class);
        WrongQuestionRemediationLogMapper logMapper = mock(WrongQuestionRemediationLogMapper.class);
        QuizOptionDiagnosisMapper diagMapper = mock(QuizOptionDiagnosisMapper.class);
        KnowledgePointMapper kpMapper = mock(KnowledgePointMapper.class);
        KnowledgeMasteryMapper mMapper = mock(KnowledgeMasteryMapper.class);
        PythonGraphClient gClient = mock(PythonGraphClient.class);
        AiWrongQuestionClient aiClient = mock(AiWrongQuestionClient.class);

        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(10L);
        q.setKnowledgePointId(2L);
        q.setStem("测试题干");
        q.setOptionsJson("[]");
        q.setAnswerJson("[\"B\"]");
        when(qMapper.selectById(10L)).thenReturn(q);
        when(wMapper.selectCount(any())).thenReturn(1L);
        when(anaMapper.findByUserQuestionOption(1L, 10L, ""))
                .thenReturn(null)
                .thenReturn(null)
                .thenAnswer(inv -> {
                    WrongQuestionAnalysisEntity concurrent = new WrongQuestionAnalysisEntity();
                    concurrent.setId(99L);
                    concurrent.setUserId(1L);
                    concurrent.setQuestionId(10L);
                    concurrent.setLastWrongOption("");
                    return concurrent;
                });
        when(anaMapper.insert(any(WrongQuestionAnalysisEntity.class))).thenThrow(new DuplicateKeyException("dup"));
        when(aiClient.analyze(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AiWrongQuestionClient.AnalyzeResult(
                        "e".repeat(80), "根因", "辨析", List.of(), List.of("步骤"), "LLM_LONG_SOURCE_NAME_OVER_32_CHARS_XYZ"));

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, aMapper, wMapper, anaMapper, logMapper, diagMapper, kpMapper, mMapper,
                gClient, aiClient, mock(QuizService.class), mock(FlashcardService.class), mock(FlashcardMapper.class),
                mock(LearningNotesService.class), mock(LearningEventPublisher.class), new ObjectMapper(), fixedClock,
                (StudyPlanMapper) null, (RedisCacheClient) null, (TransactionTemplate) null,
                (CognitiveDiagnosisCycleMapper) null, (LearningNotesMapper) null);

        var view = service.analyze(1L, 10L, false, null);
        assertThat(view.id()).isEqualTo(99L);
        assertThat(view.errorType()).hasSize(64);
        assertThat(view.source()).hasSize(32);
        verify(anaMapper).updateById(any(WrongQuestionAnalysisEntity.class));
    }

    @Test
    void verifyAttempt_usesSpacedReviewSubmitAndSyncsStudyPlanWithoutRollback() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        WrongQuestionRemediationLogMapper logMapper = mock(WrongQuestionRemediationLogMapper.class);
        KnowledgeMasteryMapper mMapper = mock(KnowledgeMasteryMapper.class);
        QuizService quizService = mock(QuizService.class);
        LearningEventPublisher publisher = mock(LearningEventPublisher.class);
        StudyPlanMapper planMapper = mock(StudyPlanMapper.class);
        CognitiveDiagnosisCycleMapper cycleMapper = mock(CognitiveDiagnosisCycleMapper.class);

        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(10L);
        q.setCourseId(1L);
        q.setKnowledgePointId(2L);
        when(qMapper.selectById(10L)).thenReturn(q);

        WrongQuestionEntity wrong = new WrongQuestionEntity();
        wrong.setId(55L);
        wrong.setUserId(1L);
        wrong.setQuestionId(10L);
        wrong.setStatus("UNMASTERED");
        when(wMapper.findOwnedForUpdate(1L, 10L)).thenReturn(wrong);

        when(quizService.submitForSpacedReview(1L, 10L, List.of("B")))
                .thenReturn(new QuizService.SubmitAnswerResponse(77L, 10L, true, List.of("B"), "解析", 1));
        when(logMapper.findByUserAndSourceQuestion(1L, 10L))
                .thenReturn(List.of(log(10L, "ORIGINAL_REDO", true), log(11L, "SIMILAR_VARIANT", true)));
        when(wMapper.update(eq(null), any())).thenReturn(1);
        when(planMapper.findPlan(eq(1L), any(LocalDate.class))).thenReturn(new StudyPlanMapper.PlanRow(88L, 1L, LocalDate.of(2026, 12, 7), 30));

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, mock(QuizAttemptMapper.class), wMapper, mock(WrongQuestionAnalysisMapper.class),
                logMapper, mock(QuizOptionDiagnosisMapper.class), mock(KnowledgePointMapper.class), mMapper,
                mock(PythonGraphClient.class), mock(AiWrongQuestionClient.class), quizService,
                mock(FlashcardService.class), mock(FlashcardMapper.class), mock(LearningNotesService.class),
                publisher, new ObjectMapper(), fixedClock, planMapper, mock(RedisCacheClient.class),
                (TransactionTemplate) null, cycleMapper, (LearningNotesMapper) null);

        var res = service.verifyAttempt(1L, 10L, 10L, List.of("B"));

        assertThat(res.autoMastered()).isTrue();
        assertThat(res.remediationStatus()).isEqualTo("VERIFIED");
        verify(quizService).submitForSpacedReview(1L, 10L, List.of("B"));
        verify(quizService, never()).submit(anyLong(), anyLong(), any());
        verify(planMapper).completePendingTaskByTypeAndTarget(eq(1L), eq(88L), eq("REVIEW"), eq(55L), any(LocalDateTime.class));
        verify(planMapper).completePendingTaskByTypeAndTarget(eq(1L), eq(88L), eq("PRACTICE"), eq(10L), any(LocalDateTime.class));
        verify(publisher).publishWrongQuestionChanged(1L, 55L);
    }

    @Test
    void toNoteAndToFlashcard_areIdempotent() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(10L);
        q.setKnowledgePointId(2L);
        when(qMapper.selectById(10L)).thenReturn(q);

        LearningNotesMapper notesMapper = mock(LearningNotesMapper.class);
        LearningNotesMapper.NoteRow existingNote = new LearningNotesMapper.NoteRow();
        existingNote.setId(123L);
        existingNote.setKnowledgePointId(2L);
        when(notesMapper.findByUserAndMarker(1L, "[错题归因#10]")).thenReturn(existingNote);

        FlashcardMapper fcMapper = mock(FlashcardMapper.class);
        FlashcardService fcService = mock(FlashcardService.class);
        when(fcMapper.findCards(eq(1L), eq(null), eq(2L), any())).thenReturn(List.of());
        when(fcService.enqueueForImmediateReview(1L, 2L)).thenThrow(new DuplicateKeyException("dup"));

        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        when(wMapper.selectCount(any())).thenReturn(1L);

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, mock(QuizAttemptMapper.class), wMapper,
                mock(WrongQuestionAnalysisMapper.class), mock(WrongQuestionRemediationLogMapper.class),
                mock(QuizOptionDiagnosisMapper.class), mock(KnowledgePointMapper.class), mock(KnowledgeMasteryMapper.class),
                mock(PythonGraphClient.class), mock(AiWrongQuestionClient.class), mock(QuizService.class),
                fcService, fcMapper, mock(LearningNotesService.class),
                mock(LearningEventPublisher.class), new ObjectMapper(), fixedClock,
                (StudyPlanMapper) null, (RedisCacheClient) null, (TransactionTemplate) null,
                (CognitiveDiagnosisCycleMapper) null, notesMapper);

        var noteSeed = service.toNote(1L, 10L);
        assertThat(noteSeed.alreadyExists()).isTrue();
        assertThat(noteSeed.noteId()).isEqualTo(123L);

        var fcSeed = service.toFlashcard(1L, 10L);
        assertThat(fcSeed.alreadyExists()).isTrue();
    }

    @Test
    void rejectsUnownedAndUnattemptedQuestionAcrossLeakageEndpointsWith403() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        QuizAttemptMapper aMapper = mock(QuizAttemptMapper.class);
        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        AiWrongQuestionClient aiClient = mock(AiWrongQuestionClient.class);
        LearningNotesService notesService = mock(LearningNotesService.class);

        QuizQuestionEntity variantQuestion = new QuizQuestionEntity();
        variantQuestion.setId(99L);
        variantQuestion.setKnowledgePointId(2L);
        variantQuestion.setStem("未作答变式题");
        variantQuestion.setAnswerJson("[\"C\"]");
        variantQuestion.setExplanation("标准解析");
        when(qMapper.selectById(99L)).thenReturn(variantQuestion);
        when(wMapper.selectCount(any())).thenReturn(0L);
        when(aMapper.selectCount(any())).thenReturn(0L);

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, aMapper, wMapper, mock(WrongQuestionAnalysisMapper.class),
                mock(WrongQuestionRemediationLogMapper.class), mock(QuizOptionDiagnosisMapper.class),
                mock(KnowledgePointMapper.class), mock(KnowledgeMasteryMapper.class),
                mock(PythonGraphClient.class), aiClient, mock(QuizService.class),
                mock(FlashcardService.class), mock(FlashcardMapper.class), notesService,
                mock(LearningEventPublisher.class), new ObjectMapper(), fixedClock,
                (StudyPlanMapper) null, (RedisCacheClient) null, (TransactionTemplate) null,
                (CognitiveDiagnosisCycleMapper) null, (LearningNotesMapper) null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.analyze(1L, 99L, false, "Bearer t"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .matches(ex -> ((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value() == 403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.remediationContext(1L, 99L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .matches(ex -> ((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value() == 403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.similarQuestions(1L, 99L, 3))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .matches(ex -> ((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value() == 403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.toFlashcard(1L, 99L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .matches(ex -> ((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value() == 403);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.toNote(1L, 99L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .matches(ex -> ((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value() == 403);

        org.mockito.Mockito.verifyNoInteractions(aiClient, notesService);
    }

    @Test
    void analyzeUsesGraphEntityCacheKeyAndBackfillsGraphCacheOnMiss() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        QuizAttemptMapper aMapper = mock(QuizAttemptMapper.class);
        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        WrongQuestionAnalysisMapper anaMapper = mock(WrongQuestionAnalysisMapper.class);
        QuizOptionDiagnosisMapper diagMapper = mock(QuizOptionDiagnosisMapper.class);
        KnowledgePointMapper kpMapper = mock(KnowledgePointMapper.class);
        PythonGraphClient gClient = mock(PythonGraphClient.class);
        AiWrongQuestionClient aiClient = mock(AiWrongQuestionClient.class);
        RedisCacheClient cache = mock(RedisCacheClient.class);

        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(15L);
        q.setKnowledgePointId(5L);
        q.setStem("数据流图题目");
        q.setOptionsJson("[]");
        q.setAnswerJson("[\"B\"]");
        when(qMapper.selectById(15L)).thenReturn(q);
        when(wMapper.selectCount(any())).thenReturn(1L);

        var kp = new edu.wfust.learning.platform.entity.KnowledgePointEntity();
        kp.setId(5L);
        kp.setName("数据流图展示名");
        kp.setGraphEntity("数据流图DFD");
        when(kpMapper.selectById(5L)).thenReturn(kp);
        when(diagMapper.selectList(any())).thenReturn(List.of());

        String expectedKey = edu.wfust.learning.platform.cache.RedisKeys.graphEntity("数据流图DFD");
        when(cache.get(expectedKey, edu.wfust.learning.platform.knowledge.GraphResponse.class))
                .thenReturn(java.util.Optional.empty());
        when(gClient.retrieve("数据流图DFD", 8)).thenReturn(new PythonGraphClient.PythonGraphResponse(
                "数据流图DFD",
                List.of(),
                List.of(new PythonGraphClient.Triple("数据流图DFD", "包含", "加工", 0.92)),
                "prompt",
                true,
                "template"
        ));
        when(aiClient.analyze(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AiWrongQuestionClient.AnalyzeResult(
                        "概念混淆", "根因", "辨析", List.of(), List.of("步骤"), "RULE_FALLBACK"));

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, aMapper, wMapper, anaMapper, mock(WrongQuestionRemediationLogMapper.class),
                diagMapper, kpMapper, mock(KnowledgeMasteryMapper.class),
                gClient, aiClient, mock(QuizService.class), mock(FlashcardService.class),
                mock(FlashcardMapper.class), mock(LearningNotesService.class),
                mock(LearningEventPublisher.class), new ObjectMapper(), fixedClock,
                (StudyPlanMapper) null, cache, (TransactionTemplate) null,
                (CognitiveDiagnosisCycleMapper) null, (LearningNotesMapper) null);

        service.analyze(1L, 15L, true, null);

        verify(cache).get(expectedKey, edu.wfust.learning.platform.knowledge.GraphResponse.class);
        verify(gClient).retrieve("数据流图DFD", 8);
        verify(cache).set(eq(expectedKey), any(edu.wfust.learning.platform.knowledge.GraphResponse.class), eq(java.time.Duration.ofMinutes(10)));
    }

    private static WrongQuestionRemediationLogEntity log(Long attemptQId, String mode, boolean correct) {
        WrongQuestionRemediationLogEntity e = new WrongQuestionRemediationLogEntity();
        e.setAttemptQuestionId(attemptQId);
        e.setVerificationMode(mode);
        e.setIsCorrect(correct);
        return e;
    }

    @Test
    void verifyAttemptLocksQuestionsInAscendingOrderSyncsReviewScheduleAndUnlocksNoteAfterTxCommit() {
        QuizQuestionMapper qMapper = mock(QuizQuestionMapper.class);
        WrongQuestionMapper wMapper = mock(WrongQuestionMapper.class);
        WrongQuestionRemediationLogMapper logMapper = mock(WrongQuestionRemediationLogMapper.class);
        QuizService quizService = mock(QuizService.class);
        LearningEventPublisher publisher = mock(LearningEventPublisher.class);
        SpacedReviewMapper spacedReviewMapper = mock(SpacedReviewMapper.class);
        LearningNotesMapper notesMapper = mock(LearningNotesMapper.class);
        LearningNotesService notesService = mock(LearningNotesService.class);
        RedisCacheClient cache = mock(RedisCacheClient.class);

        QuizQuestionEntity sourceQ = new QuizQuestionEntity();
        sourceQ.setId(50L);
        sourceQ.setCourseId(1L);
        sourceQ.setKnowledgePointId(2L);
        sourceQ.setStem("源错题");
        QuizQuestionEntity attemptQ = new QuizQuestionEntity();
        attemptQ.setId(12L);
        attemptQ.setCourseId(1L);
        attemptQ.setKnowledgePointId(2L);
        attemptQ.setStem("变式题");
        when(qMapper.selectById(50L)).thenReturn(sourceQ);
        when(qMapper.selectById(12L)).thenReturn(attemptQ);

        WrongQuestionEntity wrongSource = new WrongQuestionEntity();
        wrongSource.setId(88L);
        wrongSource.setUserId(1L);
        wrongSource.setQuestionId(50L);
        wrongSource.setStatus("UNMASTERED");
        when(wMapper.findOwnedForUpdate(1L, 12L)).thenReturn(null);
        when(wMapper.findOwnedForUpdate(1L, 50L)).thenReturn(wrongSource);
        when(quizService.submitForSpacedReview(1L, 12L, List.of("A")))
                .thenReturn(new QuizService.SubmitAnswerResponse(901L, 12L, true, List.of("A"), "解析", 1));
        when(logMapper.findByUserAndSourceQuestion(1L, 50L))
                .thenReturn(List.of(log(12L, "SIMILAR_VARIANT", true), log(13L, "SIMILAR_VARIANT", true)));
        when(wMapper.update(eq(null), any())).thenReturn(1);

        var txManager = mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        TransactionTemplate txTemplate = new TransactionTemplate(txManager);

        WrongQuestionClosedLoopService service = new WrongQuestionClosedLoopService(
                qMapper, mock(QuizAttemptMapper.class), wMapper, mock(WrongQuestionAnalysisMapper.class),
                logMapper, mock(QuizOptionDiagnosisMapper.class), mock(KnowledgePointMapper.class),
                mock(KnowledgeMasteryMapper.class), mock(PythonGraphClient.class), mock(AiWrongQuestionClient.class),
                quizService, mock(FlashcardService.class), mock(FlashcardMapper.class), notesService,
                publisher, new ObjectMapper(), fixedClock, (StudyPlanMapper) null, cache, txTemplate,
                (CognitiveDiagnosisCycleMapper) null, notesMapper, spacedReviewMapper);

        var res = service.verifyAttempt(1L, 50L, 12L, List.of("A"));
        assertThat(res.autoMastered()).isTrue();
        // 必须按 12L -> 50L 升序加行锁
        var lockOrder = org.mockito.Mockito.inOrder(wMapper);
        lockOrder.verify(wMapper).findOwnedForUpdate(1L, 12L);
        lockOrder.verify(wMapper).findOwnedForUpdate(1L, 50L);
        // 消错后同步关闭间隔复习调度并按 wrongId 发送事件
        verify(spacedReviewMapper).setState(eq(1L), eq(88L), eq("MASTERED"), any(LocalDateTime.class));
        verify(publisher).publishWrongQuestionChanged(1L, 88L);

        // 验证 toNote 先提交事务后才解锁 Redis 分布式锁
        when(wMapper.selectCount(any())).thenReturn(1L);
        when(notesMapper.findByUserAndMarker(1L, "[错题归因#50]")).thenReturn(null);
        when(cache.tryLock(eq(edu.wfust.learning.platform.cache.RedisKeys.wrongQuestionNoteSeedLock(1L, 50L)), any(), any()))
                .thenReturn(true);
        when(notesService.create(eq(1L), any())).thenReturn(new LearningNotesService.NoteView(
                701L, null, 2L, "t", "c", List.of(), LocalDateTime.now(), LocalDateTime.now()));

        var noteRes = service.toNote(1L, 50L);
        assertThat(noteRes.noteId()).isEqualTo(701L);
        var unlockOrder = org.mockito.Mockito.inOrder(txManager, cache);
        unlockOrder.verify(txManager).commit(any());
        unlockOrder.verify(cache).unlock(eq(edu.wfust.learning.platform.cache.RedisKeys.wrongQuestionNoteSeedLock(1L, 50L)), any());
    }
}
