package edu.wfust.learning.platform.quiz;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.entity.QuizAttemptEntity;
import edu.wfust.learning.platform.entity.QuizOptionDiagnosisEntity;
import edu.wfust.learning.platform.entity.QuizQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionAnalysisEntity;
import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import edu.wfust.learning.platform.flashcard.FlashcardService;
import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.mapper.FlashcardMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.QuizAttemptMapper;
import edu.wfust.learning.platform.mapper.QuizOptionDiagnosisMapper;
import edu.wfust.learning.platform.mapper.QuizQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionRemediationLogMapper;
import edu.wfust.learning.platform.messaging.LearningEventPublisher;
import edu.wfust.learning.platform.notes.LearningNotesService;
import edu.wfust.learning.platform.studyplan.StudyPlanService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 错题闭环核心编排服务：AI+三元组归因剖析、四维相似题推荐、验证式消错、闪卡/笔记幂等沉淀与计划联动。
 */
@Service
public class WrongQuestionClosedLoopService {
    public static final int TARGET_VERIFY_COUNT = 2;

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
    private final StudyPlanService studyPlanService;
    private final LearningEventPublisher eventPublisher;
    private final ObjectMapper objectMapper;
    private final Clock clock;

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
        this.studyPlanService = studyPlanProvider == null ? null : studyPlanProvider.getIfAvailable();
        this.eventPublisher = eventPublisher;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional
    public WrongAnalysisView analyze(long userId, long questionId, boolean forceRefresh, String authorization) {
        QuizQuestionEntity question = requireQuestion(questionId);
        List<String> wrongOptions = latestWrongOptions(userId, questionId);
        String normalizedWrongOpt = normalizeOptionsKey(wrongOptions);

        if (!forceRefresh) {
            WrongQuestionAnalysisEntity cached = analysisMapper.findByUserQuestionOption(userId, questionId, normalizedWrongOpt);
            if (cached != null) {
                return toAnalysisView(cached, true);
            }
        }

        KnowledgePointEntity kp = question.getKnowledgePointId() == null ? null : knowledgeMapper.selectById(question.getKnowledgePointId());
        String kpName = kp != null ? kp.getName() : "";

        List<QuizOptionDiagnosisEntity> diagEntities = diagnosisMapper.selectList(
                new QueryWrapper<QuizOptionDiagnosisEntity>()
                        .eq("question_id", questionId)
                        .eq("enabled", true)
        );
        List<AiWrongQuestionClient.StaticDiagnosis> staticDiagnoses = diagEntities.stream()
                .filter(d -> wrongOptions.isEmpty() || wrongOptions.contains(d.getOptionKey()))
                .map(d -> new AiWrongQuestionClient.StaticDiagnosis(d.getOptionKey(), d.getRationale()))
                .toList();

        List<AiWrongQuestionClient.TripleEvidence> triples = fetchTriples(kpName, 8);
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

        Instant now = Instant.now(clock);
        WrongQuestionAnalysisEntity existing = analysisMapper.findByUserQuestionOption(userId, questionId, normalizedWrongOpt);
        if (existing == null) {
            existing = new WrongQuestionAnalysisEntity();
            existing.setUserId(userId);
            existing.setQuestionId(questionId);
            existing.setLastWrongOption(normalizedWrongOpt);
            existing.setCreatedAt(now);
        }
        existing.setErrorType(result.errorType());
        existing.setRootCause(result.rootCause());
        existing.setConceptContrast(result.conceptContrast());
        existing.setRelatedTriplesJson(writeJson(result.relatedTriples()));
        existing.setRemediationStepsJson(writeJson(result.remediationSteps()));
        existing.setSource(result.source());
        existing.setUpdatedAt(now);

        if (existing.getId() == null) {
            analysisMapper.insert(existing);
        } else {
            analysisMapper.updateById(existing);
        }
        return toAnalysisView(existing, false);
    }

    public RemediationContextView remediationContext(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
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
        Long sourceKpId = source.getKnowledgePointId();
        KnowledgePointEntity sourceKp = sourceKpId == null ? null : knowledgeMapper.selectById(sourceKpId);
        String sourceKpName = sourceKp == null ? "" : sourceKp.getName();

        // 1. 获取图谱邻域与先修知识点映射
        Set<String> neighborNames = new LinkedHashSet<>();
        Map<String, String> entityToTriple = new HashMap<>();
        if (!sourceKpName.isBlank()) {
            for (AiWrongQuestionClient.TripleEvidence t : fetchTriples(sourceKpName, 10)) {
                String label = t.subject() + " - " + t.predicate() + " -> " + t.object();
                if (!t.subject().equalsIgnoreCase(sourceKpName)) {
                    neighborNames.add(t.subject().toLowerCase(Locale.ROOT));
                    entityToTriple.putIfAbsent(t.subject().toLowerCase(Locale.ROOT), label);
                }
                if (!t.object().equalsIgnoreCase(sourceKpName)) {
                    neighborNames.add(t.object().toLowerCase(Locale.ROOT));
                    entityToTriple.putIfAbsent(t.object().toLowerCase(Locale.ROOT), label);
                }
            }
        }
        Set<Long> prerequisiteKpIds = parsePrerequisiteIds(sourceKp == null ? null : sourceKp.getPrerequisitesJson());

        // 2. 获取原题静态诊断标签用于错因匹配
        Set<String> sourceDiagKeywords = diagnosisMapper.selectList(
                new QueryWrapper<QuizOptionDiagnosisEntity>().eq("question_id", questionId).eq("enabled", true)
        ).stream().map(QuizOptionDiagnosisEntity::getRationale).filter(Objects::nonNull).collect(Collectors.toSet());

        // 3. 排除原题及近期已熟练掌握的题目
        List<QuizQuestionEntity> allEnabled = questionMapper.selectList(
                new QueryWrapper<QuizQuestionEntity>()
                        .eq("enabled", true)
                        .ne("id", questionId)
                        .inSql("course_id", "SELECT id FROM course WHERE enabled = 1")
        );
        if (allEnabled.isEmpty()) return List.of();

        Set<Long> masteredKpIds = masteryMapper.selectList(
                new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id", userId).ge("mastery_score", 90)
        ).stream().map(KnowledgeMasteryEntity::getKnowledgePointId).collect(Collectors.toSet());

        Map<Long, KnowledgePointEntity> allKpMap = knowledgeMapper.selectList(new QueryWrapper<>())
                .stream().collect(Collectors.toMap(KnowledgePointEntity::getId, k -> k, (a, b) -> a));

        Set<Long> similarDiagQuestionIds = new HashSet<>();
        if (!sourceDiagKeywords.isEmpty()) {
            for (QuizOptionDiagnosisEntity d : diagnosisMapper.selectList(new QueryWrapper<QuizOptionDiagnosisEntity>().eq("enabled", true))) {
                if (!Objects.equals(d.getQuestionId(), questionId) && d.getRationale() != null) {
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
        for (QuizQuestionEntity candidate : allEnabled) {
            Long candKpId = candidate.getKnowledgePointId();
            if (candKpId != null && masteredKpIds.contains(candKpId) && !Objects.equals(candKpId, sourceKpId)) {
                continue;
            }
            KnowledgePointEntity candKp = candKpId == null ? null : allKpMap.get(candKpId);
            String candKpName = candKp == null ? "" : candKp.getName();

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
            } else if (!candKpName.isBlank() && neighborNames.stream().anyMatch(n -> candKpName.toLowerCase(Locale.ROOT).contains(n) || n.contains(candKpName.toLowerCase(Locale.ROOT)))) {
                score += 35;
                matchType = "TRIPLE_NEIGHBOR";
                String matchedKey = neighborNames.stream()
                        .filter(n -> candKpName.toLowerCase(Locale.ROOT).contains(n) || n.contains(candKpName.toLowerCase(Locale.ROOT)))
                        .findFirst().orElse("");
                tripleEvidence = entityToTriple.getOrDefault(matchedKey, "");
                matchReason = "图谱三元组邻域关联「" + candKpName + "」";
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
        double beforeMastery = readMasteryScore(userId, sourceQuestion.getKnowledgePointId());

        QuizService.SubmitAnswerResponse submitResult = quizService.submit(userId, attemptQuestionId, submitted);
        String mode = sourceQuestionId == attemptQuestionId ? "ORIGINAL_REDO" : "SIMILAR_VARIANT";

        WrongQuestionRemediationLogEntity log = new WrongQuestionRemediationLogEntity();
        log.setUserId(userId);
        log.setSourceQuestionId(sourceQuestionId);
        log.setAttemptQuestionId(attemptQuestionId);
        log.setAttemptId(submitResult.attemptId());
        log.setVerificationMode(mode);
        log.setIsCorrect(submitResult.correct());
        log.setCreatedAt(Instant.now(clock));
        remediationLogMapper.insert(log);

        List<WrongQuestionRemediationLogEntity> logs = remediationLogMapper.findByUserAndSourceQuestion(userId, sourceQuestionId);
        int verifiedCount = countEffectiveVerifications(logs);
        boolean autoMastered = false;

        if (submitResult.correct() && isVerificationSatisfied(logs)) {
            WrongQuestionEntity wrong = wrongMapper.selectOne(new QueryWrapper<WrongQuestionEntity>()
                    .eq("user_id", userId).eq("question_id", sourceQuestionId).last("LIMIT 1"));
            if (wrong != null && !"MASTERED".equals(wrong.getStatus())) {
                wrongMapper.update(null, new UpdateWrapper<WrongQuestionEntity>()
                        .eq("id", wrong.getId())
                        .set("status", "MASTERED")
                        .setSql("mastered_at = CURRENT_TIMESTAMP(6)"));
                autoMastered = true;
                eventPublisher.publishWrongQuestionChanged(userId, sourceQuestionId);
                syncStudyPlanIfPresent(userId, sourceQuestion.getKnowledgePointId());
            } else if (wrong != null) {
                autoMastered = true;
            }
        }

        double afterMastery = readMasteryScore(userId, sourceQuestion.getKnowledgePointId());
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
                Math.round((afterMastery - beforeMastery) * 10.0) / 10.0,
                nextAction
        );
    }

    @Transactional
    public FlashcardSeedResponse toFlashcard(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
        Long kpId = question.getKnowledgePointId();
        if (kpId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该题目未关联知识点，无法生成防错闪卡");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<FlashcardMapper.FlashcardRow> existing = flashcardMapper.findCards(userId, null, kpId, now);
        boolean alreadyInSchedule = !existing.isEmpty() && existing.getFirst().lastReviewedAt() != null;
        if (alreadyInSchedule) {
            return new FlashcardSeedResponse(kpId, existing.getFirst().name(), true, "该知识点的防错闪卡已在间隔复习队列中");
        }
        var card = flashcardService.review(userId, kpId, 0);
        return new FlashcardSeedResponse(kpId, card.name(), false, "已生成防错闪卡并加入间隔复习队列");
    }

    @Transactional
    public NoteSeedResponse toNote(long userId, long questionId) {
        QuizQuestionEntity question = requireQuestion(questionId);
        Long kpId = question.getKnowledgePointId();
        if (kpId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该题目未关联知识点，无法保存错题笔记");
        }
        String marker = "[错题归因#" + questionId + "]";
        var existingNotes = notesService.list(userId, null, kpId);
        for (var note : existingNotes) {
            if ((note.title() != null && note.title().contains(marker))
                    || (note.content() != null && note.content().contains(marker))) {
                return new NoteSeedResponse(note.id(), kpId, true, "该错题归因笔记已存在，已为您定位现有记录");
            }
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

    private void syncStudyPlanIfPresent(long userId, Long kpId) {
        if (studyPlanService == null || kpId == null) return;
        try {
            var today = studyPlanService.today(userId);
            if (today != null && today.tasks() != null) {
                for (var task : today.tasks()) {
                    if (Objects.equals(task.targetId(), kpId) && !"DONE".equals(task.state())) {
                        studyPlanService.updateTask(userId, task.id(), "DONE");
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 计划联动失败不阻断主闭环
        }
    }

    private double readMasteryScore(long userId, Long kpId) {
        if (kpId == null) return 0.0;
        KnowledgeMasteryEntity m = masteryMapper.selectOne(new QueryWrapper<KnowledgeMasteryEntity>()
                .eq("user_id", userId).eq("knowledge_point_id", kpId).last("LIMIT 1"));
        return m == null || m.getMasteryScore() == null ? 0.0 : m.getMasteryScore().doubleValue();
    }

    private List<AiWrongQuestionClient.TripleEvidence> fetchTriples(String kpName, int topK) {
        if (kpName == null || kpName.isBlank() || graphClient == null) return List.of();
        try {
            PythonGraphClient.PythonGraphResponse res = graphClient.retrieve(kpName, topK);
            if (res != null && res.triples() != null) {
                return res.triples().stream()
                        .map(t -> new AiWrongQuestionClient.TripleEvidence(t.subject(), t.predicate(), t.object(), t.score()))
                        .toList();
            }
        } catch (RuntimeException ignored) {
            // 图谱服务不可用时降级
        }
        return List.of();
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
            Instant updatedAt
    ) { }

    public record RemediationLogItem(Long id, Long attemptQuestionId, String verificationMode, boolean correct, Instant createdAt) { }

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
