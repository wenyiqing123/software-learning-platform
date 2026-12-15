package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.apache.ibatis.annotations.Insert;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SpacedReviewServiceTest {
    private final SpacedReviewMapper reviews = mock(SpacedReviewMapper.class);
    private final QuizService quizzes = mock(QuizService.class);
    private final WrongQuestionMapper wrong = mock(WrongQuestionMapper.class);
    private final SpacedReviewService service = new SpacedReviewService(reviews, quizzes, wrong, JsonMapper.builder().build(), Clock.fixed(Instant.parse("2026-11-19T02:00:00Z"), ZoneId.of("Asia/Shanghai")));

    @Test void wrongAnswerAlwaysSchedulesShortRetryWithoutChangingSelfRating() {
        WrongQuestionEntity entity = new WrongQuestionEntity();
        entity.setId(9L);
        entity.setUserId(7L);
        entity.setQuestionId(31L);
        entity.setStatus("UNMASTERED");
        entity.setReviewStreak(2);
        when(wrong.selectOne(any())).thenReturn(entity);
        when(reviews.findRequest(eq(7L), anyString())).thenReturn(null);
        when(reviews.findOwnedForUpdate(7L, 9L)).thenReturn(new SpacedReviewMapper.ReviewSchedule(1L, 7L, 9L, "ACTIVE", 0, LocalDateTime.now(Clock.fixed(Instant.parse("2026-11-19T02:00:00Z"), ZoneId.of("Asia/Shanghai"))).minusMinutes(1), null));
        when(quizzes.submitForSpacedReview(7L, 31L, List.of("B"))).thenReturn(new QuizService.SubmitAnswerResponse(44L, 31L, false, List.of("A"), "解析", 1));
        var result = service.submit(7, 9, new SpacedReviewService.ReviewRequest(List.of("B"), 3, UUID.fromString("00000000-0000-0000-0000-000000000001")));
        assertThat(result.correct()).isFalse();
        assertThat(result.recallRating()).isEqualTo(3);
        assertThat(result.intervalMinutes()).isEqualTo(10);
        assertThat(result.mastered()).isFalse();
        verify(reviews).updateAfterReview(eq(7L), eq(9L), eq("ACTIVE"), eq(10), any(), any(), eq(44L));
        verify(reviews).insertLog(eq(7L), eq(9L), anyString(), eq(44L), eq(3), eq(false), eq(10), any(), any(), anyString(), anyString());
    }

    @Test void replaysSameRequestWithoutSubmittingAnotherAttempt() throws Exception {
        var expected = new SpacedReviewService.ReviewResult(44L, 31L, true, List.of("A"), "解析", 2, 4_320, LocalDateTime.of(2026, 11, 22, 10, 0), false, 1);
        String response = new String(JsonMapper.builder().build().writeValueAsBytes(expected), java.nio.charset.StandardCharsets.UTF_8);
        when(wrong.selectOne(any())).thenReturn(new WrongQuestionEntity());
        when(reviews.findRequest(7L, "00000000-0000-0000-0000-000000000002")).thenReturn(Map.of("wrong_question_id", 9L, "request_json", "{\"answer\":[\"A\"],\"recallRating\":2}", "response_json", response));
        var actual = service.submit(7, 9, new SpacedReviewService.ReviewRequest(List.of("A"), 2, UUID.fromString("00000000-0000-0000-0000-000000000002")));
        assertThat(actual).isEqualTo(expected);
        verifyNoInteractions(quizzes);
    }

    @Test void doesNotAllowCrossUserReviewAccess() {
        when(wrong.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.submit(8, 9, new SpacedReviewService.ReviewRequest(List.of("A"), 2, UUID.randomUUID()))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(reviews, quizzes);
    }

    @Test void dueCanOpenOneSpecifiedWrongQuestionForAStudyPlanLink() {
        when(reviews.due(eq(7L), any())).thenReturn(List.of(
                new SpacedReviewMapper.ReviewCandidate(1L, 9L, LocalDateTime.now(), 0, 2, 31L, "定点复习", "数据流图", "SINGLE", "[]", 4L, 1L),
                new SpacedReviewMapper.ReviewCandidate(2L, 10L, LocalDateTime.now(), 0, 1, 32L, "其他复习", "需求", "SINGLE", "[]", 5L, 1L)));
        var result = service.due(7, 9L);
        assertThat(result).singleElement().satisfies(card -> assertThat(card.wrongQuestionId()).isEqualTo(9L));
    }

    @Test void missingOrNotDueTargetReturnsNotFound() {
        when(reviews.due(eq(7L), any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.due(7, 9L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test void dueAndPausedRetryWhenSyncEncountersTransientDeadlock() {
        var candidate = new SpacedReviewMapper.ReviewCandidate(1L, 9L, LocalDateTime.now(), 0, 2, 31L, "定点复习", "数据流图", "SINGLE", "[]", 4L, 1L);
        when(reviews.synchronizeOpenWrongQuestions(7L))
                .thenThrow(new DeadlockLoserDataAccessException("deadlock on first due sync", null))
                .thenReturn(0)
                .thenThrow(new DeadlockLoserDataAccessException("deadlock on first paused sync", null))
                .thenReturn(0);
        when(reviews.due(eq(7L), any())).thenReturn(List.of(candidate));
        when(reviews.paused(7L)).thenReturn(List.of(candidate));

        assertThat(service.due(7L, null)).singleElement().satisfies(card -> assertThat(card.wrongQuestionId()).isEqualTo(9L));
        assertThat(service.paused(7L)).singleElement().satisfies(card -> assertThat(card.wrongQuestionId()).isEqualTo(9L));
        verify(reviews, times(4)).synchronizeOpenWrongQuestions(7L);
    }

    @Test void rethrowsDeadlockAfterExhaustingSyncRetries() {
        doThrow(new DeadlockLoserDataAccessException("persistent deadlock", null))
                .when(reviews).synchronizeOpenWrongQuestions(7L);

        assertThatThrownBy(() -> service.due(7L, null))
                .isInstanceOf(DeadlockLoserDataAccessException.class);
        verify(reviews, times(3)).synchronizeOpenWrongQuestions(7L);
    }

    @Test void synchronizeOpenWrongQuestionsFiltersAlreadyScheduledRowsInH2MySqlMode() throws Exception {
        String sql = String.join("\n", SpacedReviewMapper.class
                .getMethod("synchronizeOpenWrongQuestions", long.class)
                .getAnnotation(Insert.class)
                .value());
        assertThat(sql).contains("NOT EXISTS");

        var ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:spaced_review_sync_it;MODE=MySQL;DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                DROP ALL OBJECTS;
                CREATE TABLE quiz_attempt (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL
                );
                CREATE TABLE wrong_question (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    question_id BIGINT NOT NULL,
                    wrong_count INT NOT NULL DEFAULT 1,
                    status VARCHAR(24) NOT NULL DEFAULT 'UNMASTERED',
                    last_wrong_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    mastered_at TIMESTAMP(6) NULL
                );
                CREATE TABLE spaced_review_schedule (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    user_id BIGINT NOT NULL,
                    wrong_question_id BIGINT NOT NULL,
                    state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
                    interval_minutes INT NOT NULL DEFAULT 0,
                    due_at TIMESTAMP(6) NOT NULL,
                    last_reviewed_at TIMESTAMP(6) NULL,
                    last_attempt_id BIGINT NULL,
                    UNIQUE KEY uk_spaced_review_wrong (wrong_question_id)
                );
                """);
        jdbc.update("INSERT INTO quiz_attempt(id, user_id, question_id) VALUES (501, 7, 31)");
        jdbc.update("INSERT INTO wrong_question(id, user_id, question_id, wrong_count, status) VALUES (9, 7, 31, 2, 'UNMASTERED')");

        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(SpacedReviewMapper.class);
        factory.setConfiguration(config);
        var sessionFactory = factory.getObject();
        assertThat(sessionFactory).isNotNull();

        try (var session = sessionFactory.openSession(true)) {
            var mapper = session.getMapper(SpacedReviewMapper.class);
            assertThat(mapper.synchronizeOpenWrongQuestions(7L)).isEqualTo(1);
            assertThat(mapper.synchronizeOpenWrongQuestions(7L)).isEqualTo(0);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM spaced_review_schedule WHERE user_id = 7 AND wrong_question_id = 9", Integer.class))
                .isEqualTo(1);
    }

    @Test void prioritizeActivatesUnmasteredWrongQuestionAndRejectsCrossUserOrMastered() {
        when(wrong.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> service.prioritize(8L, 9L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("错题不存在");

        WrongQuestionEntity mastered = new WrongQuestionEntity();
        mastered.setId(10L);
        mastered.setUserId(7L);
        mastered.setQuestionId(32L);
        mastered.setStatus("MASTERED");
        when(wrong.selectOne(any())).thenReturn(mastered);
        assertThatThrownBy(() -> service.prioritize(7L, 10L))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("已标记掌握");

        WrongQuestionEntity open = new WrongQuestionEntity();
        open.setId(9L);
        open.setUserId(7L);
        open.setQuestionId(31L);
        open.setStatus("UNMASTERED");
        when(wrong.selectOne(any())).thenReturn(open);
        when(reviews.setState(eq(7L), eq(9L), eq("ACTIVE"), any())).thenReturn(1);

        var prioritized = service.prioritize(7L, 9L);
        assertThat(prioritized.wrongQuestionId()).isEqualTo(9L);
        assertThat(prioritized.questionId()).isEqualTo(31L);
        assertThat(prioritized.state()).isEqualTo("ACTIVE");
        assertThat(prioritized.dueNow()).isTrue();
        verify(reviews).synchronizeOpenWrongQuestions(7L);
        verify(reviews).setState(eq(7L), eq(9L), eq("ACTIVE"), any());
    }
}
