package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizAttemptEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.checkin.CheckinService;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.SpacedReviewMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionRemediationLogMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class QuizService {
    private static final Logger log = LoggerFactory.getLogger(QuizService.class);
    private final QuizQuestionMapper questionMapper;
    private final QuizAttemptMapper attemptMapper;
    private final WrongQuestionMapper wrongMapper;
    private final KnowledgePointMapper knowledgeMapper;
    private final ObjectMapper objectMapper;
    private final QuizGrader grader;
    private final LearningEventPublisher eventPublisher;
    private final WrongQuestionAnalysisMapper analysisMapper;
    private final WrongQuestionRemediationLogMapper remediationLogMapper;
    private final RedisCacheClient cache;
    private final SpacedReviewMapper spacedReviewMapper;
    private final CourseMapper courseMapper;
    private final CheckinService checkinService;

    public QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                       KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                (WrongQuestionAnalysisMapper) null, (WrongQuestionRemediationLogMapper) null, (RedisCacheClient) null,
                (SpacedReviewMapper) null, (CourseMapper) null, (CheckinService) null);
    }

    public QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                       KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                       WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                analysisMapper, remediationLogMapper, (RedisCacheClient) null, (SpacedReviewMapper) null, (CourseMapper) null,
                (CheckinService) null);
    }

    QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper,
                RedisCacheClient cache) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                analysisMapper, remediationLogMapper, cache, (SpacedReviewMapper) null, (CourseMapper) null,
                (CheckinService) null);
    }

    QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper,
                RedisCacheClient cache, SpacedReviewMapper spacedReviewMapper, CourseMapper courseMapper) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                analysisMapper, remediationLogMapper, cache, spacedReviewMapper, courseMapper, (CheckinService) null);
    }

    QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper,
                RedisCacheClient cache, SpacedReviewMapper spacedReviewMapper, CourseMapper courseMapper,
                CheckinService checkinService) {
        this.questionMapper = questionMapper;
        this.attemptMapper = attemptMapper;
        this.wrongMapper = wrongMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.objectMapper = objectMapper;
        this.grader = new QuizGrader();
        this.eventPublisher = eventPublisher;
        this.analysisMapper = analysisMapper;
        this.remediationLogMapper = remediationLogMapper;
        this.cache = cache;
        this.spacedReviewMapper = spacedReviewMapper;
        this.courseMapper = courseMapper;
        this.checkinService = checkinService;
    }

    public QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                       KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                       WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper,
                       ObjectProvider<RedisCacheClient> cacheProvider,
                       ObjectProvider<SpacedReviewMapper> spacedReviewMapperProvider,
                       ObjectProvider<CourseMapper> courseMapperProvider) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                analysisMapper, remediationLogMapper, cacheProvider, spacedReviewMapperProvider, courseMapperProvider, null);
    }

    @Autowired
    public QuizService(QuizQuestionMapper questionMapper, QuizAttemptMapper attemptMapper, WrongQuestionMapper wrongMapper,
                       KnowledgePointMapper knowledgeMapper, ObjectMapper objectMapper, LearningEventPublisher eventPublisher,
                       WrongQuestionAnalysisMapper analysisMapper, WrongQuestionRemediationLogMapper remediationLogMapper,
                       ObjectProvider<RedisCacheClient> cacheProvider,
                       ObjectProvider<SpacedReviewMapper> spacedReviewMapperProvider,
                       ObjectProvider<CourseMapper> courseMapperProvider,
                       ObjectProvider<CheckinService> checkinServiceProvider) {
        this(questionMapper, attemptMapper, wrongMapper, knowledgeMapper, objectMapper, eventPublisher,
                analysisMapper, remediationLogMapper,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                spacedReviewMapperProvider == null ? null : spacedReviewMapperProvider.getIfAvailable(),
                courseMapperProvider == null ? null : courseMapperProvider.getIfAvailable(),
                checkinServiceProvider == null ? null : checkinServiceProvider.getIfAvailable());
    }

    public List<QuestionView> questions(Long knowledgePointId) {
        return questions(knowledgePointId, null);
    }

    public List<QuestionView> questions(Long knowledgePointId, Long courseId) {
        QueryWrapper<QuizQuestionEntity> query = new QueryWrapper<QuizQuestionEntity>().eq("enabled", true)
                .inSql("course_id", "SELECT id FROM course WHERE enabled = 1").orderByAsc("id");
        if (courseId != null) query.eq("course_id", courseId);
        if (knowledgePointId != null) query.eq("knowledge_point_id", knowledgePointId);
        List<QuizQuestionEntity> rows = questionMapper.selectList(query);
        if (rows.isEmpty()) return List.of();
        Map<Long, KnowledgePointEntity> pointMap = loadPointsByIds(rows.stream()
                .map(QuizQuestionEntity::getKnowledgePointId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return rows.stream().map(q -> toView(q, pointMap)).toList();
    }

    @Transactional
    public SubmitAnswerResponse submit(Long userId, Long questionId, List<String> submitted) {
        return submit(userId, questionId, submitted, true);
    }

    @Transactional
    public SubmitAnswerResponse submitForSpacedReview(Long userId, Long questionId, List<String> submitted) {
        return submit(userId, questionId, submitted, false);
    }

    private SubmitAnswerResponse submit(Long userId, Long questionId, List<String> submitted, boolean autoMasterCorrectAnswer) {
        if (submitted == null || submitted.isEmpty() || submitted.size() > 12) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效答案");
        }
        QuizQuestionEntity question = questionMapper.selectOne(new QueryWrapper<QuizQuestionEntity>()
                .eq("id", questionId).eq("enabled", true)
                .inSql("course_id", "SELECT id FROM course WHERE enabled = 1").last("LIMIT 1"));
        if (question == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题目不存在或已停用");
        }
        var optionKeys = readOptions(question.getOptionsJson()).stream().map(OptionView::key).collect(java.util.stream.Collectors.toSet());
        boolean invalid = submitted.stream().anyMatch(value -> value == null || !optionKeys.contains(value))
                || new java.util.HashSet<>(submitted).size() != submitted.size()
                || (!"MULTIPLE".equals(question.getQuestionType()) && submitted.size() != 1);
        if (invalid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择本题提供的有效选项");
        List<String> expected = readAnswers(question.getAnswerJson());
        boolean correct = grader.isCorrect(submitted, expected);
        QuizAttemptEntity attempt = new QuizAttemptEntity();
        attempt.setUserId(userId);
        attempt.setQuestionId(questionId);
        attempt.setSubmittedAnswerJson(writeJson(submitted));
        attempt.setIsCorrect(correct);
        attemptMapper.insert(attempt);

        if (correct) {
            if (autoMasterCorrectAnswer) markExistingWrongMastered(userId, questionId);
        } else {
            upsertWrongQuestion(userId, questionId);
        }

        eventPublisher.publishAfterCommit(userId, question.getKnowledgePointId(), correct, attempt.getId());
        evictUserCachesAfterCommit(userId);
        if (checkinService != null && userId != null) {
            try {
                checkinService.recordQuizAttemptQualificationAfterCommit(userId);
            } catch (RuntimeException ex) {
                log.warn("答题签到金星钩子调用失败 userId={} questionId={}: {}", userId, questionId, ex.getMessage());
            }
        }
        return new SubmitAnswerResponse(attempt.getId(), questionId, correct, expected, question.getExplanation(), attemptMapper.countForUser(userId));
    }

    public List<WrongQuestionView> wrongQuestions(Long userId) {
        return wrongQuestions(userId, false);
    }

    public List<WrongQuestionView> wrongQuestions(Long userId, boolean includeMastered) {
        QueryWrapper<WrongQuestionEntity> query = new QueryWrapper<WrongQuestionEntity>().eq("user_id", userId);
        if (!includeMastered) query.ne("status", "MASTERED");
        query.orderByDesc("wrong_count").orderByDesc("last_wrong_at");
        List<WrongQuestionEntity> wrongItems = wrongMapper.selectList(query);
        if (includeMastered) {
            wrongItems = wrongItems.stream()
                    .sorted(java.util.Comparator.comparingInt(item -> "MASTERED".equals(item.getStatus()) ? 1 : 0))
                    .toList();
        }
        if (wrongItems.isEmpty()) return List.of();

        Set<Long> questionIds = wrongItems.stream()
                .map(WrongQuestionEntity::getQuestionId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, QuizQuestionEntity> questionMap = loadQuestionsByIds(questionIds);
        Set<Long> pointIds = questionMap.values().stream()
                .map(QuizQuestionEntity::getKnowledgePointId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, KnowledgePointEntity> pointMap = loadPointsByIds(pointIds);
        Set<Long> courseIds = questionMap.values().stream()
                .map(QuizQuestionEntity::getCourseId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, CourseEntity> courseMap = loadCoursesByIds(courseIds);

        Set<Long> analyzedIds = analysisMapper == null ? Set.of()
                : new java.util.HashSet<>(analysisMapper.findAnalyzedQuestionIds(userId));
        Map<Long, List<WrongQuestionRemediationLogEntity>> correctLogsBySource = remediationLogMapper == null ? Map.of()
                : remediationLogMapper.findCorrectLogsByUser(userId).stream()
                        .collect(Collectors.groupingBy(WrongQuestionRemediationLogEntity::getSourceQuestionId));

        return wrongItems.stream().filter(item -> {
            QuizQuestionEntity q = questionMap.get(item.getQuestionId());
            if (q == null || Boolean.FALSE.equals(q.getEnabled())) return false;
            CourseEntity course = q.getCourseId() == null ? null : courseMap.get(q.getCourseId());
            if (course != null && Boolean.FALSE.equals(course.getEnabled())) return false;
            KnowledgePointEntity kp = q.getKnowledgePointId() == null ? null : pointMap.get(q.getKnowledgePointId());
            return kp == null || !Boolean.FALSE.equals(kp.getEnabled());
        }).map(item -> {
            QuizQuestionEntity question = questionMap.get(item.getQuestionId());
            KnowledgePointEntity point = question == null || question.getKnowledgePointId() == null
                    ? null : pointMap.get(question.getKnowledgePointId());
            boolean hasAnalysis = analyzedIds.contains(item.getQuestionId());
            List<WrongQuestionRemediationLogEntity> logs = correctLogsBySource.getOrDefault(item.getQuestionId(), List.of());
            int verifiedCount = WrongQuestionClosedLoopService.countEffectiveVerifications(logs);
            String remediationStatus = WrongQuestionClosedLoopService.resolveRemediationStatus(item, hasAnalysis, logs);
            return new WrongQuestionView(
                    item.getId(),
                    item.getQuestionId(),
                    question.getStem(),
                    point == null ? "课程核心基础" : point.getName(),
                    item.getWrongCount(),
                    item.getStatus(),
                    question.getKnowledgePointId(),
                    hasAnalysis,
                    remediationStatus,
                    verifiedCount,
                    WrongQuestionClosedLoopService.TARGET_VERIFY_COUNT
            );
        }).toList();
    }

    @Transactional
    public void markMastered(Long userId, Long wrongItemId) {
        WrongQuestionEntity wrong = wrongMapper.selectOne(new QueryWrapper<WrongQuestionEntity>()
                .eq("id", wrongItemId).eq("user_id", userId).last("LIMIT 1 FOR UPDATE"));
        if (wrong == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题不存在");
        wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("id", wrongItemId).eq("user_id", userId)
                .set("status", "MASTERED").setSql("mastered_at = CURRENT_TIMESTAMP(6)"));
        if (spacedReviewMapper != null) {
            spacedReviewMapper.setState(userId, wrongItemId, "MASTERED", LocalDateTime.now());
        }
        eventPublisher.publishWrongQuestionChanged(userId, wrongItemId);
        evictUserCachesAfterCommit(userId);
    }

    private void evictUserCachesAfterCommit(Long userId) {
        if (cache == null || userId == null) return;
        cache.runAfterCommit(() -> {
            String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
            cache.delete(
                    RedisKeys.dashboardOverview(userId, catalogVer),
                    RedisKeys.recommendation(userId, catalogVer),
                    RedisKeys.learnerScaffoldSignal(userId)
            );
            cache.bumpVersion(RedisKeys.teachingDashboardVersion());
            cache.bumpVersion(RedisKeys.userReportVersion(userId));
        });
    }

    @Transactional
    public SubmitAnswerResponse review(Long userId, Long wrongItemId, List<String> submitted) {
        WrongQuestionEntity wrong = wrongMapper.selectOne(new QueryWrapper<WrongQuestionEntity>()
                .eq("id", wrongItemId).eq("user_id", userId).ne("status", "MASTERED").last("LIMIT 1"));
        if (wrong == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "错题不存在或已掌握");
        return submit(userId, wrong.getQuestionId(), submitted);
    }

    private void upsertWrongQuestion(Long userId, Long questionId) {
        WrongQuestionEntity existing = wrongMapper.selectOne(new QueryWrapper<WrongQuestionEntity>()
                .eq("user_id", userId).eq("question_id", questionId).last("LIMIT 1"));
        if (existing == null) {
            WrongQuestionEntity wrong = new WrongQuestionEntity();
            wrong.setUserId(userId);
            wrong.setQuestionId(questionId);
            wrong.setWrongCount(1);
            wrong.setStatus("UNMASTERED");
            try {
                wrongMapper.insert(wrong);
            } catch (DuplicateKeyException ignored) {
                wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>()
                        .eq("user_id", userId)
                        .eq("question_id", questionId)
                        .setSql("wrong_count = wrong_count + 1")
                        .set("status", "UNMASTERED")
                        .set("mastered_at", null)
                        .setSql("last_wrong_at = CURRENT_TIMESTAMP(6)"));
            }
        } else {
            wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("id", existing.getId())
                    .setSql("wrong_count = wrong_count + 1").set("status", "UNMASTERED")
                    .set("mastered_at", null).setSql("last_wrong_at = CURRENT_TIMESTAMP(6)"));
        }
    }

    private void markExistingWrongMastered(Long userId, Long questionId) {
        WrongQuestionEntity wrong = wrongMapper.findOwnedForUpdate(userId, questionId);
        wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>().eq("user_id", userId).eq("question_id", questionId)
                .set("status", "MASTERED").setSql("mastered_at = CURRENT_TIMESTAMP(6)"));
        if (spacedReviewMapper != null && wrong != null && wrong.getId() != null) {
            spacedReviewMapper.setState(userId, wrong.getId(), "MASTERED", LocalDateTime.now());
        }
    }

    private Map<Long, CourseEntity> loadCoursesByIds(Collection<Long> ids) {
        if (courseMapper == null || ids == null || ids.isEmpty()) return Map.of();
        Map<Long, CourseEntity> map = new HashMap<>();
        List<CourseEntity> batch = courseMapper.selectByIds(ids);
        if (batch != null && !batch.isEmpty()) {
            for (CourseEntity c : batch) {
                if (c != null && c.getId() != null) map.put(c.getId(), c);
            }
            return map;
        }
        for (Long id : ids) {
            CourseEntity fallback = courseMapper.selectById(id);
            if (fallback != null) map.put(id, fallback);
        }
        return map;
    }

    private QuestionView toView(QuizQuestionEntity question, Map<Long, KnowledgePointEntity> pointMap) {
        KnowledgePointEntity point = question.getKnowledgePointId() == null ? null : pointMap.get(question.getKnowledgePointId());
        return new QuestionView(
                question.getId(),
                question.getCourseId(),
                question.getKnowledgePointId(),
                question.getQuestionType(),
                question.getStem(),
                readOptions(question.getOptionsJson()),
                point == null ? null : point.getName(),
                question.getDifficulty()
        );
    }

    private Map<Long, KnowledgePointEntity> loadPointsByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        Map<Long, KnowledgePointEntity> map = new HashMap<>();
        List<KnowledgePointEntity> batch = knowledgeMapper.selectByIds(ids);
        if (batch != null && !batch.isEmpty()) {
            for (KnowledgePointEntity p : batch) {
                if (p != null && p.getId() != null) map.put(p.getId(), p);
            }
            return map;
        }
        for (Long id : ids) {
            KnowledgePointEntity fallback = knowledgeMapper.selectById(id);
            if (fallback != null) map.put(id, fallback);
        }
        return map;
    }

    private Map<Long, QuizQuestionEntity> loadQuestionsByIds(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) return Map.of();
        Map<Long, QuizQuestionEntity> map = new HashMap<>();
        List<QuizQuestionEntity> batch = questionMapper.selectByIds(ids);
        if (batch != null && !batch.isEmpty()) {
            for (QuizQuestionEntity q : batch) {
                if (q != null && q.getId() != null) map.put(q.getId(), q);
            }
            return map;
        }
        for (Long id : ids) {
            QuizQuestionEntity fallback = questionMapper.selectById(id);
            if (fallback != null) map.put(id, fallback);
        }
        return map;
    }

    private List<OptionView> readOptions(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { throw new IllegalStateException("题目选项数据格式错误", exception); }
    }

    private List<String> readAnswers(String json) {
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception exception) { throw new IllegalStateException("题目答案数据格式错误", exception); }
    }

    private String writeJson(List<String> value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("无法保存答题记录", exception); }
    }

    public record OptionView(String key, String text) { }
    public record QuestionView(
            Long id,
            Long courseId,
            Long knowledgePointId,
            String type,
            String stem,
            List<OptionView> options,
            String knowledgePoint,
            Integer difficulty
    ) {
        public QuestionView(Long id, String type, String stem, List<OptionView> options, String knowledgePoint, Integer difficulty) {
            this(id, null, null, type, stem, options, knowledgePoint, difficulty);
        }
    }
    public record SubmitAnswerResponse(Long attemptId, Long questionId, boolean correct, List<String> correctAnswer, String explanation, long totalAttempts) { }
    public record WrongQuestionView(
            Long id,
            Long questionId,
            String question,
            String knowledgePoint,
            Integer wrongCount,
            String status,
            Long knowledgePointId,
            boolean hasAnalysis,
            String remediationStatus,
            int verifiedCount,
            int targetVerifyCount
    ) {
        public WrongQuestionView(Long id, Long questionId, String question, String knowledgePoint, Integer wrongCount, String status) {
            this(id, questionId, question, knowledgePoint, wrongCount, status, null, false,
                    "MASTERED".equals(status) ? "MANUAL_MASTERED" : "PENDING", 0, WrongQuestionClosedLoopService.TARGET_VERIFY_COUNT);
        }
    }
}
