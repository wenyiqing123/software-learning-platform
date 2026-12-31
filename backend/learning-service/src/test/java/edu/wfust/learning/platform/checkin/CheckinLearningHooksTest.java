package edu.wfust.learning.platform.checkin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.course.content.CourseStudyMapper;
import edu.wfust.learning.platform.course.content.CourseStudyService;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.QuizAttemptEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.StudyPlanMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionRemediationLogMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import edu.wfust.learning.platform.quiz.QuizService;
import edu.wfust.learning.platform.quiz.SpacedReviewService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 4 个真实学习服务对签到金星钩子的接入时机、去重条件、Mapper SQL 兼容与异常隔离。
 */
class CheckinLearningHooksTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-31T02:00:00Z"), SHANGHAI);
    private static final LocalDateTime NOW = LocalDateTime.now(FIXED_CLOCK);

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    private CourseStudyService createCourseStudyService(
            CourseMapper courses,
            CourseStudyMapper content,
            LearningEventPublisher publisher,
            CheckinService checkinService
    ) {
        return new CourseStudyService(
                courses,
                content,
                JsonMapper.builder().build(),
                providerOf(publisher),
                providerOf((StudyPlanMapper) null),
                providerOf(FIXED_CLOCK),
                providerOf((RedisCacheClient) null),
                providerOf(checkinService)
        );
    }

    private QuizService createQuizService(
            QuizQuestionMapper questions,
            QuizAttemptMapper attempts,
            WrongQuestionMapper wrongs,
            LearningEventPublisher publisher,
            CheckinService checkinService
    ) {
        return new QuizService(
                questions,
                attempts,
                wrongs,
                mock(KnowledgePointMapper.class),
                new ObjectMapper(),
                publisher,
                mock(WrongQuestionAnalysisMapper.class),
                mock(WrongQuestionRemediationLogMapper.class),
                providerOf((RedisCacheClient) null),
                providerOf((SpacedReviewMapper) null),
                providerOf((CourseMapper) null),
                providerOf(checkinService)
        );
    }

    private SpacedReviewService createSpacedReviewService(
            SpacedReviewMapper reviews,
            QuizService quizzes,
            WrongQuestionMapper wrongs,
            CheckinService checkinService
    ) {
        return new SpacedReviewService(
                reviews,
                quizzes,
                wrongs,
                JsonMapper.builder().build(),
                FIXED_CLOCK,
                providerOf((LearningEventPublisher) null),
                providerOf((RedisCacheClient) null),
                providerOf((PlatformTransactionManager) null),
                providerOf(checkinService)
        );
    }

    private FlashcardService createFlashcardService(
            FlashcardMapper mapper,
            LearningEventPublisher publisher,
            CheckinService checkinService
    ) {
        return new FlashcardService(
                mapper,
                JsonMapper.builder().build(),
                FIXED_CLOCK,
                providerOf(publisher),
                providerOf((RedisCacheClient) null),
                providerOf(checkinService)
        );
    }

    private void stubEnabledCourseAndSection(CourseMapper courses, CourseStudyMapper content, long courseId, long sectionId) {
        CourseEntity course = new CourseEntity();
        course.setId(courseId);
        course.setEnabled(true);
        when(courses.selectById(courseId)).thenReturn(course);
        when(content.sections(courseId)).thenReturn(List.of(new CourseStudyMapper.SectionRow(
                sectionId, courseId, 10L, 100L, "1.1 需求边界",
                "[]", "[]", "[]", 1, "需求分析", "需求分析"
        )));
    }

    private void stubQuizQuestion(QuizQuestionMapper questions, long questionId, long kpId) {
        QuizQuestionEntity q = new QuizQuestionEntity();
        q.setId(questionId);
        q.setCourseId(1L);
        q.setKnowledgePointId(kpId);
        q.setEnabled(true);
        q.setQuestionType("SINGLE");
        q.setStem("加工如何命名？");
        q.setOptionsJson("[{\"key\":\"A\",\"text\":\"动宾短语\"},{\"key\":\"B\",\"text\":\"名词短语\"}]");
        q.setAnswerJson("[\"A\"]");
        q.setExplanation("加工应使用动宾短语命名");
        when(questions.selectOne(any())).thenReturn(q);
    }

    private void stubSpacedReviewHappyPath(SpacedReviewMapper reviews, QuizService quizzes, WrongQuestionMapper wrongs, long userId, long wrongId, long questionId) {
        WrongQuestionEntity wrong = new WrongQuestionEntity();
        wrong.setId(wrongId);
        wrong.setUserId(userId);
        wrong.setQuestionId(questionId);
        wrong.setStatus("UNMASTERED");
        wrong.setReviewStreak(0);
        when(wrongs.selectOne(any())).thenReturn(wrong);
        when(reviews.findRequest(eq(userId), anyString())).thenReturn(null);
        when(reviews.findOwnedForUpdate(userId, wrongId)).thenReturn(
                new SpacedReviewMapper.ReviewSchedule(1L, userId, wrongId, "ACTIVE", 0, NOW.minusMinutes(1), null)
        );
        when(quizzes.submitForSpacedReview(userId, questionId, List.of("A"))).thenReturn(
                new QuizService.SubmitAnswerResponse(501L, questionId, true, List.of("A"), "解析", 3L)
        );
    }

    private void stubFlashcardHappyPath(FlashcardMapper mapper, long userId, long kpId) {
        when(mapper.existsEnabledPoint(kpId)).thenReturn(1);
        when(mapper.updateState(eq(userId), eq(kpId), anyInt(), anyInt(), any(), any())).thenReturn(1);
        when(mapper.findCards(eq(userId), eq(null), eq(kpId), any())).thenReturn(List.of(
                new FlashcardMapper.FlashcardRow(
                        kpId, 1L, "软件工程", "需求工程", 20L, "1.1 需求分析", "[]",
                        "需求分析", "需求分析", "梳理系统边界", BigDecimal.valueOf(80), BigDecimal.valueOf(80),
                        NOW, 2, 1, 4320, NOW.plusMinutes(4320), NOW
                )
        ));
    }

    @Test
    void courseStudyServiceTriggersReadingOnlyOnUnreadToReadTransition() {
        var courses = mock(CourseMapper.class);
        var content = mock(CourseStudyMapper.class);
        var publisher = mock(LearningEventPublisher.class);
        var checkin = mock(CheckinService.class);
        stubEnabledCourseAndSection(courses, content, 1L, 20L);
        var service = createCourseStudyService(courses, content, publisher, checkin);

        // null -> true：触发 READING 且先读后写再回调
        when(content.findCompleted(7L, 20L)).thenReturn(null);
        var view1 = service.saveProgress(1L, 20L, 7L, true);
        assertThat(view1.completed()).isTrue();
        InOrder order = inOrder(content, checkin);
        order.verify(content).findCompleted(7L, 20L);
        order.verify(content).saveProgress(7L, 20L, true);
        order.verify(checkin).recordStudyQualificationAfterCommit(7L, "READING");

        // false -> true：触发 READING
        when(content.findCompleted(7L, 20L)).thenReturn(false);
        service.saveProgress(1L, 20L, 7L, true);
        verify(checkin, times(2)).recordStudyQualificationAfterCommit(7L, "READING");

        // true -> true：重复标记已读，不触发
        when(content.findCompleted(7L, 20L)).thenReturn(true);
        service.saveProgress(1L, 20L, 7L, true);
        verify(checkin, times(2)).recordStudyQualificationAfterCommit(7L, "READING");

        // true -> false：取消已读，不查询原状态也不触发
        var view4 = service.saveProgress(1L, 20L, 7L, false);
        assertThat(view4.completed()).isFalse();
        verify(content, times(3)).findCompleted(7L, 20L);
        verify(checkin, times(2)).recordStudyQualificationAfterCommit(7L, "READING");
    }

    @Test
    void courseStudyMapperFindCompletedReturnsNullFalseTrueInH2MySqlMode() throws Exception {
        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:checkin_hooks_course_study_" + UUID.randomUUID().toString().replace("-", "")
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                CREATE TABLE course_study_progress (
                    user_id BIGINT NOT NULL,
                    section_id BIGINT NOT NULL,
                    completed BOOLEAN NOT NULL DEFAULT FALSE,
                    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    PRIMARY KEY (user_id, section_id)
                )
                """);

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(CourseStudyMapper.class);
        factory.setConfiguration(config);
        var sessionFactory = factory.getObject();
        assertThat(sessionFactory).isNotNull();

        try (var session = sessionFactory.openSession(true)) {
            CourseStudyMapper mapper = session.getMapper(CourseStudyMapper.class);
            assertThat(mapper.findCompleted(7L, 20L)).isNull();
            mapper.saveProgress(7L, 20L, false);
            assertThat(mapper.findCompleted(7L, 20L)).isFalse();
            mapper.saveProgress(7L, 20L, true);
            assertThat(mapper.findCompleted(7L, 20L)).isTrue();
        }
    }

    @Test
    void quizServiceSubmitAndSpacedReviewSubmitBothTriggerQuizAttemptHook() {
        var questions = mock(QuizQuestionMapper.class);
        var attempts = mock(QuizAttemptMapper.class);
        var wrongs = mock(WrongQuestionMapper.class);
        var publisher = mock(LearningEventPublisher.class);
        var checkin = mock(CheckinService.class);
        stubQuizQuestion(questions, 31L, 100L);
        when(attempts.countForUser(7L)).thenReturn(3L);
        var service = createQuizService(questions, attempts, wrongs, publisher, checkin);

        var normal = service.submit(7L, 31L, List.of("A"));
        assertThat(normal.correct()).isTrue();
        InOrder order = inOrder(attempts, publisher, checkin);
        order.verify(attempts).insert(any(QuizAttemptEntity.class));
        order.verify(publisher).publishAfterCommit(eq(7L), eq(100L), eq(true), any());
        order.verify(checkin).recordQuizAttemptQualificationAfterCommit(7L);

        var spaced = service.submitForSpacedReview(7L, 31L, List.of("A"));
        assertThat(spaced.correct()).isTrue();
        verify(checkin, times(2)).recordQuizAttemptQualificationAfterCommit(7L);
    }

    @Test
    void spacedReviewServiceSubmitTriggersReviewHookAndSkipsReplay() {
        var reviews = mock(SpacedReviewMapper.class);
        var quizzes = mock(QuizService.class);
        var wrongs = mock(WrongQuestionMapper.class);
        var checkin = mock(CheckinService.class);
        stubSpacedReviewHappyPath(reviews, quizzes, wrongs, 7L, 9L, 31L);
        var service = createSpacedReviewService(reviews, quizzes, wrongs, checkin);

        var reqKey = UUID.fromString("00000000-0000-0000-0000-000000000010");
        var result = service.submit(7L, 9L, new SpacedReviewService.ReviewRequest(List.of("A"), 2, reqKey));
        assertThat(result.correct()).isTrue();
        InOrder order = inOrder(reviews, checkin);
        order.verify(reviews).insertLog(eq(7L), eq(9L), eq(reqKey.toString()), eq(501L), eq(2), eq(true), anyInt(), any(), any(), anyString(), anyString());
        order.verify(checkin).recordStudyQualificationAfterCommit(7L, "REVIEW");

        // 幂等重放不重复触发钩子
        var replayResult = new SpacedReviewService.ReviewResult(501L, 31L, true, List.of("A"), "解析", 2, 4320, NOW.plusMinutes(4320), false, 1);
        String replayJson = JsonMapper.builder().build().writeValueAsString(replayResult);
        when(reviews.findRequest(7L, reqKey.toString())).thenReturn(Map.of(
                "wrong_question_id", 9L,
                "request_json", "{\"answer\":[\"A\"],\"recallRating\":2}",
                "response_json", replayJson
        ));
        var replayed = service.submit(7L, 9L, new SpacedReviewService.ReviewRequest(List.of("A"), 2, reqKey));
        assertThat(replayed).isEqualTo(replayResult);
        verify(checkin, times(1)).recordStudyQualificationAfterCommit(7L, "REVIEW");
    }

    @Test
    void flashcardServiceReviewTriggersFlashcardHookAfterPersistAndEvent() {
        var mapper = mock(FlashcardMapper.class);
        var publisher = mock(LearningEventPublisher.class);
        var checkin = mock(CheckinService.class);
        stubFlashcardHappyPath(mapper, 7L, 1001L);
        var service = createFlashcardService(mapper, publisher, checkin);

        var view = service.review(7L, 1001L, 2);
        assertThat(view.knowledgePointId()).isEqualTo(1001L);
        InOrder order = inOrder(mapper, publisher, checkin);
        order.verify(mapper).updateState(eq(7L), eq(1001L), eq(2), anyInt(), any(), any());
        order.verify(publisher).publishFlashcardReviewed(7L, 1001L);
        order.verify(checkin).recordStudyQualificationAfterCommit(7L, "FLASHCARD");
    }

    @Test
    void checkinHookFailuresNeverBreakAnyOfTheFourLearningServices() {
        var checkin = mock(CheckinService.class);
        doThrow(new RuntimeException("checkin down"))
                .when(checkin).recordStudyQualificationAfterCommit(anyLong(), anyString());
        doThrow(new RuntimeException("checkin down"))
                .when(checkin).recordQuizAttemptQualificationAfterCommit(anyLong());

        // 1. CourseStudyService
        var courses = mock(CourseMapper.class);
        var content = mock(CourseStudyMapper.class);
        stubEnabledCourseAndSection(courses, content, 1L, 20L);
        when(content.findCompleted(7L, 20L)).thenReturn(false);
        var courseStudyService = createCourseStudyService(courses, content, mock(LearningEventPublisher.class), checkin);
        assertThat(courseStudyService.saveProgress(1L, 20L, 7L, true).completed()).isTrue();
        verify(content).saveProgress(7L, 20L, true);

        // 2. QuizService
        var questions = mock(QuizQuestionMapper.class);
        var attempts = mock(QuizAttemptMapper.class);
        stubQuizQuestion(questions, 31L, 100L);
        when(attempts.countForUser(7L)).thenReturn(1L);
        var quizService = createQuizService(questions, attempts, mock(WrongQuestionMapper.class), mock(LearningEventPublisher.class), checkin);
        assertThat(quizService.submit(7L, 31L, List.of("A")).correct()).isTrue();
        assertThat(quizService.submitForSpacedReview(7L, 31L, List.of("A")).correct()).isTrue();
        verify(attempts, times(2)).insert(any(QuizAttemptEntity.class));

        // 3. SpacedReviewService
        var reviews = mock(SpacedReviewMapper.class);
        var quizzes = mock(QuizService.class);
        var wrongs = mock(WrongQuestionMapper.class);
        stubSpacedReviewHappyPath(reviews, quizzes, wrongs, 7L, 9L, 31L);
        var spacedReviewService = createSpacedReviewService(reviews, quizzes, wrongs, checkin);
        var reviewResult = spacedReviewService.submit(7L, 9L, new SpacedReviewService.ReviewRequest(
                List.of("A"), 2, UUID.fromString("00000000-0000-0000-0000-000000000011")));
        assertThat(reviewResult.correct()).isTrue();
        verify(reviews).insertLog(eq(7L), eq(9L), anyString(), eq(501L), eq(2), eq(true), anyInt(), any(), any(), anyString(), anyString());

        // 4. FlashcardService
        var flashcardMapper = mock(FlashcardMapper.class);
        stubFlashcardHappyPath(flashcardMapper, 7L, 1001L);
        var flashcardService = createFlashcardService(flashcardMapper, mock(LearningEventPublisher.class), checkin);
        assertThat(flashcardService.review(7L, 1001L, 2).knowledgePointId()).isEqualTo(1001L);
        verify(flashcardMapper).updateState(eq(7L), eq(1001L), eq(2), anyInt(), any(), any());

        verify(checkin, times(1)).recordStudyQualificationAfterCommit(7L, "READING");
        verify(checkin, times(2)).recordQuizAttemptQualificationAfterCommit(7L);
        verify(checkin, times(1)).recordStudyQualificationAfterCommit(7L, "REVIEW");
        verify(checkin, times(1)).recordStudyQualificationAfterCommit(7L, "FLASHCARD");
    }
}
