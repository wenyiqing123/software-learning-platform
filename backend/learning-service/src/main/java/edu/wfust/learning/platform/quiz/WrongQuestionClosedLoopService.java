package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.CognitiveDiagnosisCycleEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizAttemptEntity;
import edu.wfust.learning.platform.entity.QuizOptionDiagnosisEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.knowledge.GraphResponse;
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
import edu.wfust.learning.platform.studyplan.StudyPlanService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 错题闭环核心编排服务：AI+三元组归因剖析、四维相似题推荐、验证式消错、闪卡/笔记幂等沉淀与计划联动。
 */
@Service
public class WrongQuestionClosedLoopService {
    private static final Logger log = LoggerFactory.getLogger(WrongQuestionClosedLoopService.class);
    public static final int TARGET_VERIFY_COUNT = 2;
    private static final int MAX_WRONG_OPTION_LEN = 128;
    private static final int MAX_ERROR_TYPE_LEN = 64;
    private static final int MAX_SOURCE_LEN = 32;
    private static final ReentrantLock[] NOTE_SEED_LOCKS = createLocks(64);

    private final QuizQuestionMapper questionMapper;
    private final QuizAttemptMapper attemptMapper;
    private final WrongQuestionMapper wrongMapper;
    private final WrongQuestionAnalysisMapper analysisMapper;
    private final WrongQuestionRemediationLogMapper remediationLogMapper;
    private final QuizOptionDiagnosisMapper diagnosisMapper;
    private final KnowledgePointMapper knowledgeMapper;
    private final KnowledgeMasteryMapper masteryMapper;
    private final PythonGraphClient graphClient;
    private final AiWrongQuestionClient aiClient;
    private final QuizService quizService;
    private final FlashcardService flashcardService;
    private final FlashcardMapper flashcardMapper;
    private final LearningNotesService notesService;
    private final LearningEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final StudyPlanMapper studyPlanMapper;
    private final RedisCacheClient cache;
    private final TransactionTemplate transactionTemplate;
    private final TransactionTemplate requiresNewTemplate;
    private final CognitiveDiagnosisCycleMapper cycleMapper;
    private final LearningNotesMapper learningNotesMapper;
    private final SpacedReviewMapper spacedReviewMapper;

    public WrongQuestionClosedLoopService(
            QuizQuestionMapper questionMapper,
            QuizAttemptMapper attemptMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            WrongQuestionRemediationLogMapper remediationLogMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            KnowledgePointMapper knowledgeMapper,
            KnowledgeMasteryMapper masteryMapper,
            PythonGraphClient graphClient,
            AiWrongQuestionClient aiClient,
            QuizService quizService,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            LearningNotesService notesService,
            ObjectProvider<StudyPlanService> studyPlanProvider,
            LearningEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this(questionMapper, attemptMapper, wrongMapper, analysisMapper, remediationLogMapper, diagnosisMapper,
                knowledgeMapper, masteryMapper, graphClient, aiClient, quizService, flashcardService, flashcardMapper,
                notesService, eventPublisher, objectMapper, clock,
                (StudyPlanMapper) null, (RedisCacheClient) null, (TransactionTemplate) null,
                (CognitiveDiagnosisCycleMapper) null, (LearningNotesMapper) null, (SpacedReviewMapper) null);
    }

    @Autowired
    public WrongQuestionClosedLoopService(
            QuizQuestionMapper questionMapper,
            QuizAttemptMapper attemptMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            WrongQuestionRemediationLogMapper remediationLogMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            KnowledgePointMapper knowledgeMapper,
            KnowledgeMasteryMapper masteryMapper,
            PythonGraphClient graphClient,
            AiWrongQuestionClient aiClient,
            QuizService quizService,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            LearningNotesService notesService,
            LearningEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock,
            ObjectProvider<StudyPlanMapper> studyPlanMapperProvider,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<CognitiveDiagnosisCycleMapper> cycleMapperProvider,
            ObjectProvider<LearningNotesMapper> learningNotesMapperProvider,
            ObjectProvider<SpacedReviewMapper> spacedReviewMapperProvider
    ) {
        this(questionMapper, attemptMapper, wrongMapper, analysisMapper, remediationLogMapper, diagnosisMapper,
                knowledgeMapper, masteryMapper, graphClient, aiClient, quizService, flashcardService, flashcardMapper,
                notesService, eventPublisher, objectMapper, clock,
                studyPlanMapperProvider == null ? null : studyPlanMapperProvider.getIfAvailable(),
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                transactionTemplateProvider == null ? null : transactionTemplateProvider.getIfAvailable(),
                cycleMapperProvider == null ? null : cycleMapperProvider.getIfAvailable(),
                learningNotesMapperProvider == null ? null : learningNotesMapperProvider.getIfAvailable(),
                spacedReviewMapperProvider == null ? null : spacedReviewMapperProvider.getIfAvailable());
    }

    WrongQuestionClosedLoopService(
            QuizQuestionMapper questionMapper,
            QuizAttemptMapper attemptMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            WrongQuestionRemediationLogMapper remediationLogMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            KnowledgePointMapper knowledgeMapper,
            KnowledgeMasteryMapper masteryMapper,
            PythonGraphClient graphClient,
            AiWrongQuestionClient aiClient,
            QuizService quizService,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            LearningNotesService notesService,
            LearningEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock,
            StudyPlanMapper studyPlanMapper,
            RedisCacheClient cache,
            TransactionTemplate transactionTemplate,
            CognitiveDiagnosisCycleMapper cycleMapper,
            LearningNotesMapper learningNotesMapper
    ) {
        this(questionMapper, attemptMapper, wrongMapper, analysisMapper, remediationLogMapper, diagnosisMapper,
                knowledgeMapper, masteryMapper, graphClient, aiClient, quizService, flashcardService, flashcardMapper,
                notesService, eventPublisher, objectMapper, clock, studyPlanMapper, cache, transactionTemplate,
                cycleMapper, learningNotesMapper, (SpacedReviewMapper) null);
    }

    WrongQuestionClosedLoopService(
            QuizQuestionMapper questionMapper,
            QuizAttemptMapper attemptMapper,
            WrongQuestionMapper wrongMapper,
            WrongQuestionAnalysisMapper analysisMapper,
            WrongQuestionRemediationLogMapper remediationLogMapper,
            QuizOptionDiagnosisMapper diagnosisMapper,
            KnowledgePointMapper knowledgeMapper,
            KnowledgeMasteryMapper masteryMapper,
            PythonGraphClient graphClient,
            AiWrongQuestionClient aiClient,
            QuizService quizService,
            FlashcardService flashcardService,
            FlashcardMapper flashcardMapper,
            LearningNotesService notesService,
            LearningEventPublisher eventPublisher,
            ObjectMapper objectMapper,
            Clock clock,
            StudyPlanMapper studyPlanMapper,
            RedisCacheClient cache,
            TransactionTemplate transactionTemplate,
            CognitiveDiagnosisCycleMapper cycleMapper,
            LearningNotesMapper learningNotesMapper,
            SpacedReviewMapper spacedReviewMapper
    ) {
        this.questionMapper = questionMapper;
        this.attemptMapper = attemptMapper;
        this.wrongMapper = wrongMapper;
        this.analysisMapper = analysisMapper;
        this.remediationLogMapper = remediationLogMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.masteryMapper = masteryMapper;
        this.graphClient = graphClient;
        this.aiClient = aiClient;
        this.quizService = quizService;
        this.flashcardService = flashcardService;
        this.flashcardMapper = flashcardMapper;
        this.notesService = notesService;
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.studyPlanMapper = studyPlanMapper;
        this.cache = cache;
        this.transactionTemplate = transactionTemplate;
        if (transactionTemplate != null && transactionTemplate.getTransactionManager() != null) {
            TransactionTemplate nextTx = new TransactionTemplate(transactionTemplate.getTransactionManager());
            nextTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTemplate = nextTx;
        } else {
            this.requiresNewTemplate = transactionTemplate;
        }
        this.cycleMapper = cycleMapper;
        this.learningNotesMapper = learningNotesMapper;
        this.spacedReviewMapper = spacedReviewMapper;
    }

    private static ReentrantLock[] createLocks(int count) {
        ReentrantLock[] locks = new ReentrantLock[count];
        for (int i = 0; i < count; i++) {
            locks[i] = new ReentrantLock();
        }
        return locks;
    }

    /**
     * 注意：外部 HTTP 调用（Python 图谱与 AI 归因）故意放在无事务阶段执行，仅对最终 upsert 开短事务，
     * 防止长耗时请求占满 HikariCP 连接池。
     */
    public WrongAnalysisView analyze(long userId, long questionId, boolean forceRefresh, String authorization) {
        QuizQuestionEntity question = requireQuestion(questionId);
        requireOwnedWrongOrAttempted(userId, questionId);
        List<String> wrongOptions = latestWrongOptions(userId, questionId);
        String normalizedWrongOpt = truncate(normalizeOptionsKey(wrongOptions), MAX_WRONG_OPTION_LEN);

        if (!forceRefresh) {
            WrongQuestionAnalysisEntity cached = analysisMapper.findByUserQuestionOption(userId, questionId, normalizedWrongOpt);
            if (cached != null) {
                return toAnalysisView(cached, true);
            }
        }

        KnowledgePointEntity kp = question.getKnowledgePointId() == null ? null : knowledgeMapper.selectById(question.getKnowledgePointId());
        String kpName = kp != null ? kp.getName() : "";
        String graphEntityKey = resolveGraphEntityKey(kp);

        List<QuizOptionDiagnosisEntity> diagEntities = diagnosisMapper.selectList(
                new QueryWrapper<QuizOptionDiagnosisEntity>()
                        .eq("question_id", questionId)
                        .eq("enabled", true)
        );
        List<AiWrongQuestionClient.StaticDiagnosis> staticDiagnoses = diagEntities.stream()
                .filter(d -> wrongOptions.isEmpty() || wrongOptions.contains(d.getOptionKey()))
                .map(d -> new AiWrongQuestionClient.StaticDiagnosis(d.getOptionKey(), d.getRationale()))
                .toList();

        List<AiWrongQuestionClient.TripleEvidence> triples = fetchTriplesCached(graphEntityKey, 8);
        List<QuizService.OptionView> options = readOptions(question.getOptionsJson());
        List<String> correctOptions = readStringList(question.getAnswerJson());

        AiWrongQuestionClient.AnalyzeResult result = aiClient.analyze(
                authorization,
                question.getStem(),
                options,
                correctOptions,
                wrongOptions,
                question.getExplanation(),
                staticDiagnoses,
                kpName,
                triples
        );

        WrongQuestionAnalysisEntity saved = executeInTx(() -> upsertAnalysis(userId, questionId, normalizedWrongOpt, result));
        return toAnalysisView(saved, false);
    }

    private WrongQuestionAnalysisEntity upsertAnalysis(
            long userId,
            long questionId,
            String normalizedWrongOpt,
            AiWrongQuestionClient.AnalyzeResult result
    ) {
        LocalDateTime now = LocalDateTime.now(clock);
        WrongQuestionAnalysisEntity existing = analysisMapper.findByUserQuestionOption(userId, questionId, normalizedWrongOpt);
        if (existing == null) {
            existing = new WrongQuestionAnalysisEntity();
            existing.setUserId(userId);
            existing.setQuestionId(questionId);
            existing.setLastWrongOption(truncate(normalizedWrongOpt, MAX_WRONG_OPTION_LEN));
            existing.setCreatedAt(now);
        }
        applyAnalyzeFields(existing, result, now);

        if (existing.getId() == null) {
            try {
                analysisMapper.insert(existing);
            } catch (DuplicateKeyException ignored) {
                // 并发双击触发唯一键冲突时回查并执行更新
                WrongQuestionAnalysisEntity concurrent = analysisMapper.findByUserQuestionOption(userId, questionId, normalizedWrongOpt);
                if (concurrent != null) {
                    applyAnalyzeFields(concurrent, result, now);
                    analysisMapper.updateById(concurrent);
                    existing = concurrent;
                }
            }
        } else {
            analysisMapper.updateById(existing);
        }
        if (cache != null) {
            cache.runAfterCommit(() -> cache.bumpVersion(RedisKeys.teachingDashboardVersion()));
        }
        return existing;
    }

    private void applyAnalyzeFields(WrongQuestionAnalysisEntity target, AiWrongQuestionClient.AnalyzeResult result, LocalDateTime now) {
        String errorType = truncate(nonBlank(result.errorType(), "概念混淆"), MAX_ERROR_TYPE_LEN);
        String source = truncate(nonBlank(result.source(), "RULE_FALLBACK"), MAX_SOURCE_LEN);
        target.setErrorType(errorType);
        target.setRootCause(nonBlank(result.rootCause(), "请结合知识点定义与三元组关系重新核对题意。"));
        target.setConceptContrast(result.conceptContrast() == null ? "" : result.conceptContrast());
        target.setRelatedTriplesJson(writeJson(result.relatedTriples() == null ? List.of() : result.relatedTriples()));
        target.setRemediationStepsJson(writeJson(result.remediationSteps() == null ? List.of() : result.remediationSteps()));
        target.setSource(source);
        target.setUpdatedAt(now);
    }

    public RemediationContextView remediationContext(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
        requireOwnedWrongOrAttempted(userId, questionId);
        KnowledgePointEntity kp = question.getKnowledgePointId() == null ? null : knowledgeMapper.selectById(question.getKnowledgePointId());
        WrongQuestionEntity wrongItem = wrongMapper.selectOne(new QueryWrapper<WrongQuestionEntity>()
                .eq("user_id", userId).eq("question_id", questionId).last("LIMIT 1"));
        WrongQuestionAnalysisEntity latestAnalysis = analysisMapper.findLatestByUserQuestion(userId, questionId);
        List<WrongQuestionRemediationLogEntity> logs = remediationLogMapper.findByUserAndSourceQuestion(userId, questionId);

        int verifiedCount = countEffectiveVerifications(logs);
        String status = resolveRemediationStatus(wrongItem, latestAnalysis != null, logs);

        return new RemediationContextView(
                questionId,
                question.getKnowledgePointId(),
                kp == null ? null : kp.getName(),
                wrongItem == null ? 0 : wrongItem.getWrongCount(),
                status,
                verifiedCount,
                TARGET_VERIFY_COUNT,
                latestAnalysis == null ? null : toAnalysisView(latestAnalysis, true),
                logs.stream().limit(10).map(l -> new RemediationLogItem(
                        l.getId(), l.getAttemptQuestionId(), l.getVerificationMode(), Boolean.TRUE.equals(l.getIsCorrect()), l.getCreatedAt()
                )).toList()
        );
    }

    public List<SimilarQuestionView> similarQuestions(long userId, long questionId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 8));
        QuizQuestionEntity source = requireQuestion(questionId);
        requireOwnedWrongOrAttempted(userId, questionId);
        Long sourceKpId = source.getKnowledgePointId();
        KnowledgePointEntity sourceKp = sourceKpId == null ? null : knowledgeMapper.selectById(sourceKpId);
        String sourceKpName = sourceKp == null ? "" : sourceKp.getName();
        String sourceGraphKey = resolveGraphEntityKey(sourceKp);

        Set<String> neighborNames = new LinkedHashSet<>();
        Map<String, String> entityToTriple = new HashMap<>();
        if (!sourceGraphKey.isBlank()) {
            for (AiWrongQuestionClient.TripleEvidence t : fetchTriplesCached(sourceGraphKey, 10)) {
                String label = t.subject() + " - " + t.predicate() + " -> " + t.object();
                if (!t.subject().equalsIgnoreCase(sourceKpName) && !t.subject().equalsIgnoreCase(sourceGraphKey)) {
                    String lower = t.subject().toLowerCase(Locale.ROOT);
                    neighborNames.add(lower);
                    entityToTriple.putIfAbsent(lower, label);
                }
                if (!t.object().equalsIgnoreCase(sourceKpName) && !t.object().equalsIgnoreCase(sourceGraphKey)) {
                    String lower = t.object().toLowerCase(Locale.ROOT);
                    neighborNames.add(lower);
                    entityToTriple.putIfAbsent(lower, label);
                }
            }
        }
        Set<Long> prerequisiteKpIds = parsePrerequisiteIds(sourceKp == null ? null : sourceKp.getPrerequisitesJson());

        Set<String> sourceDiagKeywords = diagnosisMapper.selectList(
                new QueryWrapper<QuizOptionDiagnosisEntity>().eq("question_id", questionId).eq("enabled", true)
        ).stream().map(QuizOptionDiagnosisEntity::getRationale).filter(Objects::nonNull).collect(Collectors.toSet());

        // 按同课程与有效启用条件下推过滤，避免全库全表扫描
        QueryWrapper<QuizQuestionEntity> candQuery = new QueryWrapper<QuizQuestionEntity>()
                .eq("enabled", true)
                .ne("id", questionId)
                .inSql("course_id", "SELECT id FROM course WHERE enabled = 1");
        if (source.getCourseId() != null) {
            candQuery.eq("course_id", source.getCourseId());
        }
        List<QuizQuestionEntity> candidates = questionMapper.selectList(candQuery);
        if (candidates.isEmpty()) return List.of();

        Set<Long> masteredKpIds = masteryMapper.selectList(
                new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id", userId).ge("mastery_score", 90)
        ).stream().map(KnowledgeMasteryEntity::getKnowledgePointId).collect(Collectors.toSet());

        QueryWrapper<KnowledgePointEntity> kpQuery = new QueryWrapper<KnowledgePointEntity>().eq("enabled", true);
        if (source.getCourseId() != null) {
            kpQuery.eq("course_id", source.getCourseId());
        }
        Map<Long, KnowledgePointEntity> courseKpMap = knowledgeMapper.selectList(kpQuery)
                .stream().collect(Collectors.toMap(KnowledgePointEntity::getId, k -> k, (a, b) -> a));

        Set<Long> candidateIds = candidates.stream().map(QuizQuestionEntity::getId).collect(Collectors.toSet());
        Set<Long> similarDiagQuestionIds = new HashSet<>();
        if (!sourceDiagKeywords.isEmpty() && !candidateIds.isEmpty()) {
            for (QuizOptionDiagnosisEntity d : diagnosisMapper.selectList(
                    new QueryWrapper<QuizOptionDiagnosisEntity>().eq("enabled", true).in("question_id", candidateIds))) {
                if (d.getRationale() != null) {
                    for (String kw : sourceDiagKeywords) {
                        if (kw.length() >= 4 && d.getRationale().contains(kw.substring(0, Math.min(4, kw.length())))) {
                            similarDiagQuestionIds.add(d.getQuestionId());
                            break;
                        }
                    }
                }
            }
        }

        int sourceDiff = source.getDifficulty() == null ? 2 : source.getDifficulty();
        List<ScoredSimilar> scored = new ArrayList<>();
        for (QuizQuestionEntity candidate : candidates) {
            Long candKpId = candidate.getKnowledgePointId();
            if (candKpId != null && masteredKpIds.contains(candKpId) && !Objects.equals(candKpId, sourceKpId)) {
                continue;
            }
            KnowledgePointEntity candKp = candKpId == null ? null : courseKpMap.get(candKpId);
            String candKpName = candKp == null ? "" : candKp.getName();
            String candKpLower = candKpName.toLowerCase(Locale.ROOT);

            double score = 0.0;
            String matchType = "SAME_KP";
            String matchReason = "同知识点巩固";
            String tripleEvidence = "";

            if (Objects.equals(candKpId, sourceKpId)) {
                score += 50;
                matchType = "SAME_KP";
                matchReason = "同知识点「" + sourceKpName + "」同源变式巩固";
            } else if (candKpId != null && prerequisiteKpIds.contains(candKpId)) {
                score += 40;
                matchType = "PREREQUISITE";
                matchReason = "前置先修知识点「" + candKpName + "」补弱";
            } else if (!candKpLower.isBlank()) {
                String matchedKey = null;
                for (String neighbor : neighborNames) {
                    if (candKpLower.contains(neighbor) || neighbor.contains(candKpLower)) {
                        matchedKey = neighbor;
                        break;
                    }
                }
                if (matchedKey != null) {
                    score += 35;
                    matchType = "TRIPLE_NEIGHBOR";
                    tripleEvidence = entityToTriple.getOrDefault(matchedKey, "");
                    matchReason = "图谱三元组邻域关联「" + candKpName + "」";
                }
            }

            if (similarDiagQuestionIds.contains(candidate.getId())) {
                score += 25;
                if (score <= 25) {
                    matchType = "SIMILAR_MISCONCEPTION";
                    matchReason = "相似易混选项错因辨析";
                }
            }

            if (score <= 0) continue;

            int candDiff = candidate.getDifficulty() == null ? 2 : candidate.getDifficulty();
            if (candDiff == sourceDiff || candDiff == sourceDiff - 1) {
                score += 15;
            } else if (candDiff == sourceDiff + 1) {
                score += 5;
            }

            scored.add(new ScoredSimilar(candidate, candKpName, score, matchType, matchReason, tripleEvidence));
        }

        return scored.stream()
                .sorted(Comparator.comparingDouble(ScoredSimilar::score).reversed()
                        .thenComparing(s -> s.entity().getId()))
                .limit(safeLimit)
                .map(s -> new SimilarQuestionView(
                        s.entity().getId(),
                        s.entity().getQuestionType(),
                        s.entity().getStem(),
                        readOptions(s.entity().getOptionsJson()),
                        s.kpName(),
                        s.entity().getDifficulty(),
                        s.matchType(),
                        s.matchReason(),
                        s.tripleEvidence()
                ))
                .toList();
    }

    @Transactional
    public VerifyAttemptResponse verifyAttempt(long userId, long sourceQuestionId, long attemptQuestionId, List<String> submitted) {
        QuizQuestionEntity sourceQuestion = requireQuestion(sourceQuestionId);
        QuizQuestionEntity attemptQuestion = sourceQuestionId == attemptQuestionId
                ? sourceQuestion : requireQuestion(attemptQuestionId);

        // 按题目 ID 升序锁定源错题与变式题对应 wrong_question 行，彻底消除互为变式题并发校验 AB-BA 死锁
        WrongQuestionEntity wrongLocked;
        if (sourceQuestionId == attemptQuestionId) {
            wrongLocked = wrongMapper.findOwnedForUpdate(userId, sourceQuestionId);
        } else {
            long firstId = Math.min(sourceQuestionId, attemptQuestionId);
            long secondId = Math.max(sourceQuestionId, attemptQuestionId);
            WrongQuestionEntity firstLocked = wrongMapper.findOwnedForUpdate(userId, firstId);
            WrongQuestionEntity secondLocked = wrongMapper.findOwnedForUpdate(userId, secondId);
            wrongLocked = firstId == sourceQuestionId ? firstLocked : secondLocked;
        }

        KnowledgeMasteryEntity currentMastery = readMasteryEntity(userId, attemptQuestion.getKnowledgePointId());
        // 使用 submitForSpacedReview，确保原题重做对 1 次不会提前标 MASTERED，严格走闭环验证条件
        QuizService.SubmitAnswerResponse submitResult = quizService.submitForSpacedReview(userId, attemptQuestionId, submitted);
        double projectedDelta = projectMasteryDelta(currentMastery, submitResult.correct());

        String mode = sourceQuestionId == attemptQuestionId ? "ORIGINAL_REDO" : "SIMILAR_VARIANT";
        LocalDateTime now = LocalDateTime.now(clock);

        WrongQuestionRemediationLogEntity logEntry = new WrongQuestionRemediationLogEntity();
        logEntry.setUserId(userId);
        logEntry.setSourceQuestionId(sourceQuestionId);
        logEntry.setAttemptQuestionId(attemptQuestionId);
        logEntry.setAttemptId(submitResult.attemptId());
        logEntry.setVerificationMode(mode);
        logEntry.setIsCorrect(submitResult.correct());
        logEntry.setCreatedAt(now);
        remediationLogMapper.insert(logEntry);

        List<WrongQuestionRemediationLogEntity> logs = remediationLogMapper.findByUserAndSourceQuestion(userId, sourceQuestionId);
        int verifiedCount = countEffectiveVerifications(logs);
        boolean autoMastered = false;

        if (submitResult.correct() && isVerificationSatisfied(logs)) {
            if (wrongLocked != null && !"MASTERED".equals(wrongLocked.getStatus())) {
                int updated = wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>()
                        .eq("id", wrongLocked.getId())
                        .ne("status", "MASTERED")
                        .set("status", "MASTERED")
                        .set("mastered_at", now));
                if (updated > 0) {
                    autoMastered = true;
                    if (spacedReviewMapper != null) {
                        spacedReviewMapper.setState(userId, wrongLocked.getId(), "MASTERED", now);
                    }
                    eventPublisher.publishWrongQuestionChanged(userId, wrongLocked.getId());
                    final Long courseId = sourceQuestion.getCourseId();
                    final long masteredWrongId = wrongLocked.getId();
                    runAfterCommitDirect(() -> executeInRequiresNewTx(() -> {
                        invalidateActiveCycleGuidance(userId, courseId);
                        syncStudyPlanTasks(userId, masteredWrongId, attemptQuestionId, now);
                        return null;
                    }));
                }
            } else if (wrongLocked != null) {
                autoMastered = true;
            }
        }

        if (cache != null) {
            cache.runAfterCommit(() -> {
                cache.delete(RedisKeys.dashboardOverview(userId), RedisKeys.recommendation(userId));
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
                cache.bumpVersion(RedisKeys.userReportVersion(userId));
            });
        }

        String nextAction = autoMastered
                ? "已完成验证式消错！建议进入间隔复习或生成防错闪卡巩固记忆。"
                : (submitResult.correct()
                    ? "回答正确，再完成 " + Math.max(0, TARGET_VERIFY_COUNT - verifiedCount) + " 道同源变式题即可完成消错。"
                    : "本题仍有偏差，已记入错题本，建议先查看关联三元组与先修知识点。");

        return new VerifyAttemptResponse(
                submitResult.attemptId(),
                sourceQuestionId,
                attemptQuestionId,
                submitResult.correct(),
                submitResult.correctAnswer(),
                submitResult.explanation(),
                mode,
                verifiedCount,
                TARGET_VERIFY_COUNT,
                autoMastered,
                autoMastered ? "VERIFIED" : "VERIFYING",
                projectedDelta,
                nextAction
        );
    }

    @Transactional
    public FlashcardSeedResponse toFlashcard(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
        requireOwnedWrongOrAttempted(userId, questionId);
        Long kpId = question.getKnowledgePointId();
        if (kpId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该题目未关联知识点，无法生成防错闪卡");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashcardMapper.FlashcardRow> existing = flashcardMapper.findCards(userId, null, kpId, now);
        boolean alreadyInSchedule = !existing.isEmpty() && existing.getFirst().nextDueAt() != null;
        if (alreadyInSchedule) {
            return new FlashcardSeedResponse(kpId, existing.getFirst().name(), true, "该知识点的防错闪卡已在间隔复习队列中");
        }
        try {
            var card = flashcardService.enqueueForImmediateReview(userId, kpId);
            return new FlashcardSeedResponse(kpId, card.name(), false, "已生成防错闪卡并加入间隔复习队列");
        } catch (DuplicateKeyException ignored) {
            String kpName = existing.isEmpty() ? "防错闪卡" : existing.getFirst().name();
            return new FlashcardSeedResponse(kpId, kpName, true, "该知识点的防错闪卡已在间隔复习队列中");
        }
    }

    public NoteSeedResponse toNote(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
        requireOwnedWrongOrAttempted(userId, questionId);
        Long kpId = question.getKnowledgePointId();
        if (kpId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该题目未关联知识点，无法保存错题笔记");
        }
        String marker = "[错题归因#" + questionId + "]";
        NoteSeedResponse fastExisting = findExistingNoteByMarker(userId, kpId, marker);
        if (fastExisting != null) {
            return fastExisting;
        }
        ReentrantLock localLock = NOTE_SEED_LOCKS[Math.floorMod(Objects.hash(userId, questionId), NOTE_SEED_LOCKS.length)];
        localLock.lock();
        String lockKey = RedisKeys.wrongQuestionNoteSeedLock(userId, questionId);
        String lockToken = UUID.randomUUID().toString();
        boolean locked = cache == null || cache.tryLock(lockKey, lockToken, Duration.ofSeconds(5));
        try {
            if (!locked) {
                NoteSeedResponse concurrent = findExistingNoteByMarker(userId, kpId, marker);
                if (concurrent != null) {
                    return concurrent;
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT, "正在生成错题笔记，请勿重复点击");
            }
            return executeInTx(() -> {
                NoteSeedResponse existing = findExistingNoteByMarker(userId, kpId, marker);
                if (existing != null) {
                    return existing;
                }

                WrongQuestionAnalysisEntity analysis = analysisMapper.findLatestByUserQuestion(userId, questionId);
                StringBuilder content = new StringBuilder();
                content.append(marker).append("\n");
                content.append("**题干摘要**：").append(question.getStem()).append("\n\n");
                if (analysis != null) {
                    content.append("**错因类型**：").append(analysis.getErrorType()).append("\n");
                    content.append("**核心剖析**：").append(analysis.getRootCause()).append("\n");
                    if (analysis.getConceptContrast() != null && !analysis.getConceptContrast().isBlank()) {
                        content.append("**概念辨析**：").append(analysis.getConceptContrast()).append("\n");
                    }
                    List<AiWrongQuestionClient.TripleInsight> triples = readTriples(analysis.getRelatedTriplesJson());
                    if (!triples.isEmpty()) {
                        content.append("\n**关键知识三元组**：\n");
                        for (var t : triples) {
                            content.append("- ").append(t.subject()).append(" → ").append(t.predicate()).append(" → ").append(t.object()).append("\n");
                        }
                    }
                } else if (question.getExplanation() != null && !question.getExplanation().isBlank()) {
                    content.append("**标准解析**：").append(question.getExplanation()).append("\n");
                }

                var created = notesService.create(userId, new LearningNotesService.NoteRequest(
                        null,
                        kpId,
                        "错题复盘 " + marker,
                        content.toString(),
                        List.of("错题归因", "闭环复盘")
                ));
                return new NoteSeedResponse(created.id(), kpId, false, "已保存至错题笔记");
            });
        } finally {
            if (cache != null && locked) {
                cache.unlock(lockKey, lockToken);
            }
            localLock.unlock();
        }
    }

    private NoteSeedResponse findExistingNoteByMarker(long userId, Long kpId, String marker) {
        if (learningNotesMapper != null) {
            LearningNotesMapper.NoteRow row = learningNotesMapper.findByUserAndMarker(userId, marker);
            if (row != null) {
                return new NoteSeedResponse(row.getId(), kpId, true, "该错题归因笔记已存在，已为您定位现有记录");
            }
            return null;
        }
        var existingNotes = notesService.list(userId, null, kpId);
        for (var note : existingNotes) {
            if ((note.title() != null && note.title().contains(marker))
                    || (note.content() != null && note.content().contains(marker))) {
                return new NoteSeedResponse(note.id(), kpId, true, "该错题归因笔记已存在，已为您定位现有记录");
            }
        }
        return null;
    }

    public static int countEffectiveVerifications(List<WrongQuestionRemediationLogEntity> logs) {
        if (logs == null || logs.isEmpty()) return 0;
        return (int) logs.stream()
                .filter(l -> Boolean.TRUE.equals(l.getIsCorrect()))
                .map(WrongQuestionRemediationLogEntity::getAttemptQuestionId)
                .distinct()
                .count();
    }

    public static boolean isVerificationSatisfied(List<WrongQuestionRemediationLogEntity> logs) {
        if (logs == null || logs.isEmpty()) return false;
        boolean originalCorrect = logs.stream()
                .anyMatch(l -> Boolean.TRUE.equals(l.getIsCorrect()) && "ORIGINAL_REDO".equals(l.getVerificationMode()));
        long similarCorrectCount = logs.stream()
                .filter(l -> Boolean.TRUE.equals(l.getIsCorrect()) && "SIMILAR_VARIANT".equals(l.getVerificationMode()))
                .map(WrongQuestionRemediationLogEntity::getAttemptQuestionId)
                .distinct()
                .count();
        return (originalCorrect && similarCorrectCount >= 1) || similarCorrectCount >= TARGET_VERIFY_COUNT;
    }

    public static String resolveRemediationStatus(WrongQuestionEntity wrongItem, boolean hasAnalysis, List<WrongQuestionRemediationLogEntity> logs) {
        if (wrongItem != null && "MASTERED".equals(wrongItem.getStatus())) {
            return isVerificationSatisfied(logs) ? "VERIFIED" : "MANUAL_MASTERED";
        }
        if (isVerificationSatisfied(logs)) {
            return "VERIFIED";
        }
        if (countEffectiveVerifications(logs) > 0) {
            return "VERIFYING";
        }
        return hasAnalysis ? "ANALYZED" : "PENDING";
    }

    /**
     * 按 KnowledgeMasteryMapper.recordAttempt 完全一致的 SQL 算术口径预测本次作答的掌握度增量：
     * mastery_score = ROUND((correct_count + (correct?1:0)) * 100.0 / (attempt_count + 1), 2)
     */
    public static double projectMasteryDelta(KnowledgeMasteryEntity current, boolean correct) {
        double before = (current == null || current.getMasteryScore() == null)
                ? 0.0 : current.getMasteryScore().doubleValue();
        int prevAttempts = (current == null || current.getAttemptCount() == null) ? 0 : Math.max(0, current.getAttemptCount());
        int prevCorrect = (current == null || current.getCorrectCount() == null) ? 0 : Math.max(0, current.getCorrectCount());
        int nextAttempts = prevAttempts + 1;
        int nextCorrect = prevCorrect + (correct ? 1 : 0);
        double after = BigDecimal.valueOf(nextCorrect * 100.0 / nextAttempts)
                .setScale(2, RoundingMode.HALF_UP)
                .doubleValue();
        return Math.round((after - before) * 100.0) / 100.0;
    }

    private void syncStudyPlanTasks(long userId, long wrongQuestionId, long attemptQuestionId, LocalDateTime now) {
        if (studyPlanMapper == null) return;
        try {
            StudyPlanMapper.PlanRow todayPlan = studyPlanMapper.findPlan(userId, LocalDate.now(clock));
            if (todayPlan == null || todayPlan.id() == null) return;
            studyPlanMapper.completePendingTaskByTypeAndTarget(userId, todayPlan.id(), "REVIEW", wrongQuestionId, now);
            studyPlanMapper.completePendingTaskByTypeAndTarget(userId, todayPlan.id(), "PRACTICE", attemptQuestionId, now);
        } catch (RuntimeException ex) {
            log.warn("错题消错同步当日学习计划任务失败 userId={}: {}", userId, ex.getMessage());
        }
    }

    private void invalidateActiveCycleGuidance(long userId, Long courseId) {
        if (cycleMapper == null || courseId == null) return;
        try {
            // guidance_json 列为 TEXT NOT NULL，写空串促使下次访问重新生成结合最新错因的导学
            cycleMapper.update(null, new UpdateWrapper<CognitiveDiagnosisCycleEntity>()
                    .eq("user_id", userId)
                    .eq("course_id", courseId)
                    .eq("status", "ACTIVE")
                    .set("guidance_json", "")
                    .set("updated_at", LocalDateTime.now(clock)));
        } catch (RuntimeException ex) {
            log.warn("失效活跃认知诊断导学缓存失败 userId={} courseId={}: {}", userId, courseId, ex.getMessage());
        }
    }

    private KnowledgeMasteryEntity readMasteryEntity(long userId, Long kpId) {
        if (kpId == null) return null;
        return masteryMapper.selectOne(new QueryWrapper<KnowledgeMasteryEntity>()
                .eq("user_id", userId).eq("knowledge_point_id", kpId).last("LIMIT 1"));
    }

    private static String resolveGraphEntityKey(KnowledgePointEntity kp) {
        if (kp == null) {
            return "";
        }
        if (kp.getGraphEntity() != null && !kp.getGraphEntity().isBlank()) {
            return kp.getGraphEntity().trim();
        }
        return kp.getName() == null ? "" : kp.getName().trim();
    }

    private List<AiWrongQuestionClient.TripleEvidence> fetchTriplesCached(String kpEntity, int topK) {
        if (kpEntity == null || kpEntity.isBlank()) return List.of();
        String trimmed = kpEntity.trim();
        int spaceId = graphClient == null ? 1 : graphClient.spaceId();
        String cacheKey = RedisKeys.graphEntity(spaceId, trimmed);
        if (cache != null) {
            try {
                var cachedGraph = cache.get(cacheKey, GraphResponse.class);
                if (cachedGraph.isPresent() && cachedGraph.get().edges() != null && !cachedGraph.get().edges().isEmpty()) {
                    return cachedGraph.get().edges().stream()
                            .limit(topK)
                            .map(e -> new AiWrongQuestionClient.TripleEvidence(e.source(), e.label(), e.target(), e.score()))
                            .toList();
                }
            } catch (RuntimeException ex) {
                log.warn("读取知识图谱 Redis 缓存失败 entity={}: {}", trimmed, ex.getMessage());
            }
        }
        if (graphClient == null) return List.of();
        try {
            PythonGraphClient.PythonGraphResponse res = graphClient.retrieve(trimmed, topK);
            if (res != null && res.triples() != null && !res.triples().isEmpty()) {
                backfillGraphCache(cacheKey, res);
                return res.triples().stream()
                        .map(t -> new AiWrongQuestionClient.TripleEvidence(t.subject(), t.predicate(), t.object(), t.score()))
                        .toList();
            }
        } catch (RuntimeException ex) {
            log.warn("调用 Python 图谱检索失败 entity={}: {}", trimmed, ex.getMessage());
        }
        return List.of();
    }

    private void backfillGraphCache(String cacheKey, PythonGraphClient.PythonGraphResponse res) {
        if (cache == null || res == null || res.triples() == null || res.triples().isEmpty()) {
            return;
        }
        try {
            var nodes = new LinkedHashMap<String, GraphResponse.GraphNode>();
            var unique = new LinkedHashMap<List<String>, GraphResponse.GraphEdge>();
            var validTriples = res.triples().stream()
                    .filter(t -> t.subject() != null && !t.subject().isBlank()
                            && t.object() != null && !t.object().isBlank()
                            && t.predicate() != null && !t.predicate().isBlank())
                    .toList();
            for (var t : validTriples) {
                nodes.putIfAbsent(t.subject(), new GraphResponse.GraphNode(t.subject(), t.subject(), "knowledge"));
                nodes.putIfAbsent(t.object(), new GraphResponse.GraphNode(t.object(), t.object(), "knowledge"));
                var edge = new GraphResponse.GraphEdge(
                        t.subject(), t.object(), t.predicate(), Double.isFinite(t.score()) ? t.score() : 0);
                unique.merge(List.of(t.subject(), t.predicate(), t.object()), edge,
                        (o, n) -> o.score() >= n.score() ? o : n);
            }
            if (!nodes.isEmpty()) {
                cache.set(cacheKey, new GraphResponse(List.copyOf(nodes.values()), List.copyOf(unique.values()), validTriples, true), Duration.ofMinutes(10));
            }
        } catch (RuntimeException ex) {
            log.warn("回填知识图谱 Redis 缓存失败 key={}: {}", cacheKey, ex.getMessage());
        }
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    private <T> T executeInRequiresNewTx(Supplier<T> action) {
        if (requiresNewTemplate != null) {
            return requiresNewTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    private static void runAfterCommitDirect(Runnable action) {
        if (action == null) return;
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    private void requireOwnedWrongOrAttempted(long userId, long questionId) {
        long wrongCount = wrongMapper.selectCount(new QueryWrapper<WrongQuestionEntity>()
                .eq("user_id", userId)
                .eq("question_id", questionId));
        if (wrongCount > 0L) {
            return;
        }
        long attemptCount = attemptMapper.selectCount(new QueryWrapper<QuizAttemptEntity>()
                .eq("user_id", userId)
                .eq("question_id", questionId));
        if (attemptCount > 0L) {
            return;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅支持对已作答或已加入错题本的题目执行该操作");
    }

    private List<String> latestWrongOptions(long userId, long questionId) {
        QuizAttemptEntity attempt = attemptMapper.selectOne(new QueryWrapper<QuizAttemptEntity>()
                .eq("user_id", userId)
                .eq("question_id", questionId)
                .eq("is_correct", false)
                .orderByDesc("id")
                .last("LIMIT 1"));
        if (attempt == null) return List.of();
        return readStringList(attempt.getSubmittedAnswerJson());
    }

    static String normalizeOptionsKey(List<String> options) {
        if (options == null || options.isEmpty()) return "";
        return options.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .sorted()
                .collect(Collectors.joining(","));
    }

    static String truncate(String value, int maxLen) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static String nonBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    private QuizQuestionEntity requireQuestion(long questionId) {
        QuizQuestionEntity q = questionMapper.selectById(questionId);
        if (q == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题目不存在");
        }
        return q;
    }

    private Set<Long> parsePrerequisiteIds(String json) {
        if (json == null || json.isBlank()) return Set.of();
        try {
            List<Long> ids = objectMapper.readValue(json, new TypeReference<>() { });
            return ids == null ? Set.of() : new HashSet<>(ids);
        } catch (Exception ignored) {
            return Set.of();
        }
    }

    private List<QuizService.OptionView> readOptions(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception ignored) { return List.of(); }
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception ignored) { return List.of(); }
    }

    private List<AiWrongQuestionClient.TripleInsight> readTriples(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return objectMapper.readValue(json, new TypeReference<>() { }); }
        catch (Exception ignored) { return List.of(); }
    }

    private String writeJson(Object value) {
        try { return objectMapper.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("无法序列化闭环数据", e); }
    }

    private WrongAnalysisView toAnalysisView(WrongQuestionAnalysisEntity e, boolean fromCache) {
        return new WrongAnalysisView(
                e.getId(),
                e.getQuestionId(),
                e.getLastWrongOption(),
                e.getErrorType(),
                e.getRootCause(),
                e.getConceptContrast(),
                readTriples(e.getRelatedTriplesJson()),
                readStringList(e.getRemediationStepsJson()),
                e.getSource(),
                fromCache,
                e.getUpdatedAt()
        );
    }

    private record ScoredSimilar(
            QuizQuestionEntity entity,
            String kpName,
            double score,
            String matchType,
            String matchReason,
            String tripleEvidence
    ) { }

    public record WrongAnalysisView(
            Long id,
            Long questionId,
            String lastWrongOption,
            String errorType,
            String rootCause,
            String conceptContrast,
            List<AiWrongQuestionClient.TripleInsight> relatedTriples,
            List<String> remediationSteps,
            String source,
            boolean cached,
            LocalDateTime updatedAt
    ) { }

    public record RemediationLogItem(Long id, Long attemptQuestionId, String verificationMode, boolean correct, LocalDateTime createdAt) { }

    public record RemediationContextView(
            Long questionId,
            Long knowledgePointId,
            String knowledgePointName,
            int wrongCount,
            String remediationStatus,
            int verifiedCount,
            int targetVerifyCount,
            WrongAnalysisView analysis,
            List<RemediationLogItem> logs
    ) { }

    public record SimilarQuestionView(
            Long id,
            String type,
            String stem,
            List<QuizService.OptionView> options,
            String knowledgePoint,
            Integer difficulty,
            String matchType,
            String matchReason,
            String tripleEvidence
    ) { }

    public record VerifyAttemptResponse(
            Long attemptId,
            Long sourceQuestionId,
            Long attemptQuestionId,
            boolean correct,
            List<String> correctAnswer,
            String explanation,
            String verificationMode,
            int verifiedCount,
            int targetVerifyCount,
            boolean autoMastered,
            String remediationStatus,
            double masteryDelta,
            String nextAction
    ) { }

    public record FlashcardSeedResponse(Long knowledgePointId, String knowledgePointName, boolean alreadyExists, String message) { }

    public record NoteSeedResponse(Long noteId, Long knowledgePointId, boolean alreadyExists, String message) { }
}
