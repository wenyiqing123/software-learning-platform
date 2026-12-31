package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinService;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class SpacedReviewService {
    private static final Logger log = LoggerFactory.getLogger(SpacedReviewService.class);
    private static final int SYNC_LOCK_STRIPES = 64;
    private static final int MAX_SYNC_ATTEMPTS = 3;
    private static final long SYNC_RETRY_BACKOFF_MS = 25L;
    private static final Object[] USER_SYNC_LOCKS = createSyncLocks();

    private final SpacedReviewMapper reviews;
    private final QuizService quizzes;
    private final WrongQuestionMapper wrongQuestions;
    private final ObjectMapper json;
    private final Clock clock;
    private final LearningEventPublisher eventPublisher;
    private final RedisCacheClient cache;
    private final TransactionTemplate syncTransactionTemplate;
    private final CheckinService checkinService;
    private final SpacedReviewPolicy policy = new SpacedReviewPolicy();

    public SpacedReviewService(SpacedReviewMapper reviews, QuizService quizzes, WrongQuestionMapper wrongQuestions, ObjectMapper json, Clock clock) {
        this(reviews, quizzes, wrongQuestions, json, clock, (LearningEventPublisher) null, (RedisCacheClient) null, (PlatformTransactionManager) null, (CheckinService) null);
    }

    SpacedReviewService(SpacedReviewMapper reviews, QuizService quizzes, WrongQuestionMapper wrongQuestions, ObjectMapper json, Clock clock, LearningEventPublisher eventPublisher) {
        this(reviews, quizzes, wrongQuestions, json, clock, eventPublisher, (RedisCacheClient) null, (PlatformTransactionManager) null, (CheckinService) null);
    }

    SpacedReviewService(SpacedReviewMapper reviews, QuizService quizzes, WrongQuestionMapper wrongQuestions, ObjectMapper json, Clock clock, LearningEventPublisher eventPublisher, RedisCacheClient cache) {
        this(reviews, quizzes, wrongQuestions, json, clock, eventPublisher, cache, (PlatformTransactionManager) null, (CheckinService) null);
    }

    SpacedReviewService(
            SpacedReviewMapper reviews,
            QuizService quizzes,
            WrongQuestionMapper wrongQuestions,
            ObjectMapper json,
            Clock clock,
            LearningEventPublisher eventPublisher,
            RedisCacheClient cache,
            PlatformTransactionManager txManager
    ) {
        this(reviews, quizzes, wrongQuestions, json, clock, eventPublisher, cache, txManager, (CheckinService) null);
    }

    SpacedReviewService(
            SpacedReviewMapper reviews,
            QuizService quizzes,
            WrongQuestionMapper wrongQuestions,
            ObjectMapper json,
            Clock clock,
            LearningEventPublisher eventPublisher,
            RedisCacheClient cache,
            PlatformTransactionManager txManager,
            CheckinService checkinService
    ) {
        this.reviews = reviews;
        this.quizzes = quizzes;
        this.wrongQuestions = wrongQuestions;
        this.json = json;
        this.clock = clock;
        this.eventPublisher = eventPublisher;
        this.cache = cache;
        this.syncTransactionTemplate = buildSyncTemplate(txManager);
        this.checkinService = checkinService;
    }

    public SpacedReviewService(
            SpacedReviewMapper reviews,
            QuizService quizzes,
            WrongQuestionMapper wrongQuestions,
            ObjectMapper json,
            Clock clock,
            ObjectProvider<LearningEventPublisher> publisherProvider,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider
    ) {
        this(reviews, quizzes, wrongQuestions, json, clock, publisherProvider, cacheProvider, txManagerProvider, null);
    }

    @Autowired
    public SpacedReviewService(
            SpacedReviewMapper reviews,
            QuizService quizzes,
            WrongQuestionMapper wrongQuestions,
            ObjectMapper json,
            Clock clock,
            ObjectProvider<LearningEventPublisher> publisherProvider,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            ObjectProvider<CheckinService> checkinServiceProvider
    ) {
        this(
                reviews,
                quizzes,
                wrongQuestions,
                json,
                clock,
                publisherProvider == null ? null : publisherProvider.getIfAvailable(),
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                txManagerProvider == null ? null : txManagerProvider.getIfAvailable(),
                checkinServiceProvider == null ? null : checkinServiceProvider.getIfAvailable()
        );
    }

    public List<ReviewCard> due(long userId, Long targetWrongId) {
        LocalDateTime now = LocalDateTime.now(clock);
        synchronizeSafely(userId);
        List<SpacedReviewMapper.ReviewCandidate> rows = reviews.due(userId, now);
        if (targetWrongId != null) {
            rows = rows.stream().filter(row -> targetWrongId.equals(row.wrongQuestionId())).toList();
            if (rows.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该错题未到复习时间或不存在");
            }
        }
        return rows.stream().map(this::toCard).toList();
    }

    public List<ReviewCard> paused(long userId) {
        synchronizeSafely(userId);
        return reviews.paused(userId).stream().map(this::toCard).toList();
    }

    private ReviewCard toCard(SpacedReviewMapper.ReviewCandidate row) {
        return new ReviewCard(row.wrongQuestionId(), row.questionId(), row.question(), row.knowledgePoint(), row.questionType(), readOptions(row.optionsJson()), row.wrongCount(), row.dueAt(), row.intervalMinutes(), row.sectionId());
    }

    @Transactional
    public ReviewResult submit(long userId, long wrongId, ReviewRequest request) {
        LocalDateTime now = LocalDateTime.now(clock);
        WrongQuestionEntity wrong = wrongQuestions.selectOne(new QueryWrapper<WrongQuestionEntity>().eq("id", wrongId).eq("user_id", userId).last("LIMIT 1 FOR UPDATE"));
        if (wrong == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题不存在");
        Map<String, Object> prior = reviews.findRequest(userId, request.requestKey().toString());
        if (prior != null) {
            if (((Number) prior.get("wrong_question_id")).longValue() != wrongId || !requestJson(request).equals(prior.get("request_json")))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "复习请求编号已用于其他提交");
            return readResult((String) prior.get("response_json"));
        }
        if ("MASTERED".equals(wrong.getStatus())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该错题已掌握，请从错题列表重新开启");
        synchronize(userId);
        SpacedReviewMapper.ReviewSchedule schedule = reviews.findOwnedForUpdate(userId, wrongId);
        if (schedule == null || !"ACTIVE".equals(schedule.state())) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "复习任务不存在或已暂停");
        if (schedule.dueAt().isAfter(now)) throw new ResponseStatusException(HttpStatus.CONFLICT, "该题尚未到复习时间");
        var answer = quizzes.submitForSpacedReview(userId, wrong.getQuestionId(), request.answer());
        int prevInterval = schedule.intervalMinutes() == null ? 0 : schedule.intervalMinutes();
        int prevStreak = wrong.getReviewStreak() == null ? 0 : wrong.getReviewStreak();
        int wrongCount = wrong.getWrongCount() == null ? 0 : wrong.getWrongCount();
        double elapsedDays = schedule.lastReviewedAt() == null
                ? 0.0
                : Math.max(0.0, java.time.Duration.between(schedule.lastReviewedAt(), now).toMinutes() / 1440.0);
        int interval = policy.scheduleDsr(request.recallRating(), answer.correct(), prevInterval, prevStreak, wrongCount, elapsedDays).intervalMinutes();
        LocalDateTime next = now.plusMinutes(interval);
        int streak = answer.correct() && request.recallRating() >= 2 ? prevStreak + 1 : 0;
        boolean mastered = streak >= 3;
        reviews.updateAfterReview(userId, wrongId, mastered ? "MASTERED" : "ACTIVE", interval, next, now, answer.attemptId());
        wrongQuestions.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("id", wrongId).eq("user_id", userId).set("review_streak", streak).set("status", mastered ? "MASTERED" : "UNMASTERED").set("mastered_at", mastered ? now : null));
        ReviewResult result = new ReviewResult(answer.attemptId(), answer.questionId(), answer.correct(), answer.correctAnswer(), answer.explanation(), request.recallRating(), interval, next, mastered, streak);
        reviews.insertLog(userId, wrongId, request.requestKey().toString(), answer.attemptId(), request.recallRating(), answer.correct(), interval, now, next, writeResult(result), requestJson(request));
        evictUserCachesAfterCommit(userId);
        if (checkinService != null) {
            try {
                checkinService.recordStudyQualificationAfterCommit(userId, "REVIEW");
            } catch (RuntimeException ex) {
                log.warn("间隔复习签到金星钩子调用失败 userId={} wrongId={}: {}", userId, wrongId, ex.getMessage());
            }
        }
        return result;
    }

    @Transactional
    public void setState(long userId, long wrongId, String state) {
        if (!List.of("ACTIVE", "PAUSED", "MASTERED").contains(state)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的复习状态");
        WrongQuestionEntity wrong = wrongQuestions.selectOne(new QueryWrapper<WrongQuestionEntity>().eq("id", wrongId).eq("user_id", userId).last("LIMIT 1 FOR UPDATE"));
        if (wrong == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题不存在");
        if (!"MASTERED".equals(state)) wrongQuestions.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("id", wrongId).eq("user_id", userId).set("status", "UNMASTERED").set("mastered_at", null));
        synchronize(userId);
        if ("MASTERED".equals(state)) wrongQuestions.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("id", wrongId).eq("user_id", userId).set("status", "MASTERED").setSql("mastered_at=CURRENT_TIMESTAMP(6)"));
        if (reviews.setState(userId, wrongId, state, LocalDateTime.now(clock)) == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "复习任务不存在");
        if (eventPublisher != null) eventPublisher.publishWrongQuestionChanged(userId, wrongId);
        evictUserCachesAfterCommit(userId);
    }

    @Transactional
    public PrioritizeResult prioritize(long userId, long wrongId) {
        LocalDateTime now = LocalDateTime.now(clock);
        WrongQuestionEntity wrong = wrongQuestions.selectOne(new QueryWrapper<WrongQuestionEntity>()
                .eq("id", wrongId)
                .eq("user_id", userId)
                .last("LIMIT 1 FOR UPDATE"));
        if (wrong == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题不存在");
        }
        if ("MASTERED".equals(wrong.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该错题已标记掌握，无需优先调度复习");
        }
        synchronize(userId);
        if (reviews.setState(userId, wrongId, "ACTIVE", now) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "复习任务不存在");
        }
        if (eventPublisher != null) {
            eventPublisher.publishWrongQuestionChanged(userId, wrongId);
        }
        evictUserCachesAfterCommit(userId);
        return new PrioritizeResult(wrong.getId(), wrong.getQuestionId(), "ACTIVE", now, true);
    }

    private void synchronizeSafely(long userId) {
        Object lock = USER_SYNC_LOCKS[Math.floorMod(userId, SYNC_LOCK_STRIPES)];
        synchronized (lock) {
            for (int attempt = 1; ; attempt++) {
                try {
                    if (syncTransactionTemplate != null) {
                        syncTransactionTemplate.executeWithoutResult(status -> synchronize(userId));
                    } else {
                        synchronize(userId);
                    }
                    return;
                } catch (DeadlockLoserDataAccessException | CannotAcquireLockException | CannotSerializeTransactionException ex) {
                    if (attempt >= MAX_SYNC_ATTEMPTS) {
                        throw ex;
                    }
                    pauseBeforeRetry(attempt);
                }
            }
        }
    }

    private static Object[] createSyncLocks() {
        Object[] locks = new Object[SYNC_LOCK_STRIPES];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    private static TransactionTemplate buildSyncTemplate(PlatformTransactionManager txManager) {
        if (txManager == null) return null;
        TransactionTemplate template = new TransactionTemplate(txManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    private static void pauseBeforeRetry(int attempt) {
        try {
            Thread.sleep(SYNC_RETRY_BACKOFF_MS * attempt);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private void evictUserCachesAfterCommit(long userId) {
        if (cache == null) return;
        cache.runAfterCommit(() -> {
            cache.delete(RedisKeys.dashboardOverview(userId), RedisKeys.recommendation(userId));
            cache.bumpVersion(RedisKeys.teachingDashboardVersion());
            cache.bumpVersion(RedisKeys.userReportVersion(userId));
        });
    }

    private void synchronize(long userId) {
        reviews.synchronizeOpenWrongQuestions(userId);
        reviews.reopenNewlyUnmastered(userId);
        reviews.resetAfterNewAttempt(userId);
    }

    private String requestJson(ReviewRequest request) { try { return json.writeValueAsString(new RequestPayload(request.answer(), request.recallRating())); } catch (Exception e) { throw new IllegalStateException("无法校验复习请求", e); } }
    private List<QuizService.OptionView> readOptions(String raw) { try { return json.readValue(raw, new tools.jackson.core.type.TypeReference<>() {}); } catch (Exception e) { throw new IllegalStateException("题目选项数据格式错误", e); } }
    private String writeResult(ReviewResult result) { try { return json.writeValueAsString(result); } catch (Exception e) { throw new IllegalStateException("无法保存复习结果", e); } }
    private ReviewResult readResult(String raw) { try { return json.readValue(raw, ReviewResult.class); } catch (Exception e) { throw new IllegalStateException("复习结果记录格式错误", e); } }
    private record RequestPayload(List<String> answer, int recallRating) { }
    public record ReviewRequest(List<String> answer, int recallRating, UUID requestKey) { }
    public record ReviewCard(Long wrongQuestionId, Long questionId, String question, String knowledgePoint, String questionType, List<QuizService.OptionView> options, Integer wrongCount, LocalDateTime dueAt, Integer previousIntervalMinutes, Long sectionId) { }
    public record ReviewResult(Long attemptId, Long questionId, boolean correct, List<String> correctAnswer, String explanation, int recallRating, int intervalMinutes, LocalDateTime nextDueAt, boolean mastered, int consecutiveSuccessfulReviews) { }
    public record PrioritizeResult(Long wrongQuestionId, Long questionId, String state, LocalDateTime dueAt, boolean dueNow) { }
}
