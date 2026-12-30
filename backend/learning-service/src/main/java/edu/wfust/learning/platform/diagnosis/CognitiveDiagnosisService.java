package edu.wfust.learning.platform.diagnosis;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ChapterMasterySummary;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.CycleSummaryView;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.FeynmanRecordRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.FeynmanRecordResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapRequest;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GoalSkillGapResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GuidanceResult;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.InitialNodeSnapshot;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearnerScaffoldSignal;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.LearningPathwayResponse;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.NodeState;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PathNodePlan;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PlannedPathway;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ProfileResult;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.RediagnosisNodeDelta;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.RediagnosisReport;
import edu.wfust.learning.platform.entity.CognitiveDiagnosisCycleEntity;
import edu.wfust.learning.platform.entity.CourseEntity;
import edu.wfust.learning.platform.entity.FeynmanDiagnosisRecordEntity;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.KnowledgePointEntity;
import edu.wfust.learning.platform.evaluation.CognitiveLoadCodec;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisCycleMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.CourseChapterRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.DifficultyAttemptRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.FlashcardStateRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.LatestFeynmanRow;
import edu.wfust.learning.platform.mapper.CognitiveDiagnosisMapper.SectionResourceRow;
import edu.wfust.learning.platform.mapper.CourseMapper;
import edu.wfust.learning.platform.mapper.EvaluationMapper;
import edu.wfust.learning.platform.mapper.FeynmanDiagnosisRecordMapper;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.KnowledgePointMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionAnalysisMapper;
import edu.wfust.learning.platform.mapper.WrongQuestionMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 融合多源学情与知识图谱约束的认知诊断、最简路径生成、LLM 循证导学与再诊断闭环服务。
 */
@Service
public class CognitiveDiagnosisService {
    private final CourseMapper courseMapper;
    private final KnowledgePointMapper pointMapper;
    private final KnowledgeMasteryMapper masteryMapper;
    private final WrongQuestionMapper wrongQuestionMapper;
    private final CognitiveDiagnosisMapper diagnosisMapper;
    private final FeynmanDiagnosisRecordMapper feynmanRecordMapper;
    private final CognitiveDiagnosisCycleMapper cycleMapper;
    private final AiLearningGuidanceClient guidanceClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final Clock clock;
    private final RedisCacheClient cacheClient;
    private final WrongQuestionAnalysisMapper analysisMapper;
    private final TransactionTemplate transactionTemplate;
    private final EvaluationMapper evaluationMapper;

    private static final Duration SCAFFOLD_SIGNAL_TTL = Duration.ofSeconds(120);

    public CognitiveDiagnosisService(
            CourseMapper courseMapper,
            KnowledgePointMapper pointMapper,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongQuestionMapper,
            CognitiveDiagnosisMapper diagnosisMapper,
            FeynmanDiagnosisRecordMapper feynmanRecordMapper,
            CognitiveDiagnosisCycleMapper cycleMapper,
            AiLearningGuidanceClient guidanceClient,
            StringRedisTemplate redis,
            ObjectMapper json,
            Clock clock
    ) {
        this(courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, redis, json, clock,
                (RedisCacheClient) null, (WrongQuestionAnalysisMapper) null, (TransactionTemplate) null);
    }

    @Autowired
    public CognitiveDiagnosisService(
            CourseMapper courseMapper,
            KnowledgePointMapper pointMapper,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongQuestionMapper,
            CognitiveDiagnosisMapper diagnosisMapper,
            FeynmanDiagnosisRecordMapper feynmanRecordMapper,
            CognitiveDiagnosisCycleMapper cycleMapper,
            AiLearningGuidanceClient guidanceClient,
            StringRedisTemplate redis,
            ObjectMapper json,
            Clock clock,
            ObjectProvider<RedisCacheClient> cacheProvider,
            ObjectProvider<WrongQuestionAnalysisMapper> analysisMapperProvider,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<EvaluationMapper> evaluationMapperProvider
    ) {
        this(
                courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, redis, json, clock,
                cacheProvider == null ? null : cacheProvider.getIfAvailable(),
                analysisMapperProvider == null ? null : analysisMapperProvider.getIfAvailable(),
                transactionTemplateProvider == null ? null : transactionTemplateProvider.getIfAvailable(),
                evaluationMapperProvider == null ? null : evaluationMapperProvider.getIfAvailable()
        );
    }

    CognitiveDiagnosisService(
            CourseMapper courseMapper,
            KnowledgePointMapper pointMapper,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongQuestionMapper,
            CognitiveDiagnosisMapper diagnosisMapper,
            FeynmanDiagnosisRecordMapper feynmanRecordMapper,
            CognitiveDiagnosisCycleMapper cycleMapper,
            AiLearningGuidanceClient guidanceClient,
            StringRedisTemplate redis,
            ObjectMapper json,
            Clock clock,
            RedisCacheClient cacheClient,
            WrongQuestionAnalysisMapper analysisMapper
    ) {
        this(courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, redis, json, clock,
                cacheClient, analysisMapper, (TransactionTemplate) null, (EvaluationMapper) null);
    }

    CognitiveDiagnosisService(
            CourseMapper courseMapper,
            KnowledgePointMapper pointMapper,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongQuestionMapper,
            CognitiveDiagnosisMapper diagnosisMapper,
            FeynmanDiagnosisRecordMapper feynmanRecordMapper,
            CognitiveDiagnosisCycleMapper cycleMapper,
            AiLearningGuidanceClient guidanceClient,
            StringRedisTemplate redis,
            ObjectMapper json,
            Clock clock,
            RedisCacheClient cacheClient,
            WrongQuestionAnalysisMapper analysisMapper,
            TransactionTemplate transactionTemplate
    ) {
        this(courseMapper, pointMapper, masteryMapper, wrongQuestionMapper, diagnosisMapper,
                feynmanRecordMapper, cycleMapper, guidanceClient, redis, json, clock,
                cacheClient, analysisMapper, transactionTemplate, (EvaluationMapper) null);
    }

    CognitiveDiagnosisService(
            CourseMapper courseMapper,
            KnowledgePointMapper pointMapper,
            KnowledgeMasteryMapper masteryMapper,
            WrongQuestionMapper wrongQuestionMapper,
            CognitiveDiagnosisMapper diagnosisMapper,
            FeynmanDiagnosisRecordMapper feynmanRecordMapper,
            CognitiveDiagnosisCycleMapper cycleMapper,
            AiLearningGuidanceClient guidanceClient,
            StringRedisTemplate redis,
            ObjectMapper json,
            Clock clock,
            RedisCacheClient cacheClient,
            WrongQuestionAnalysisMapper analysisMapper,
            TransactionTemplate transactionTemplate,
            EvaluationMapper evaluationMapper
    ) {
        this.courseMapper = courseMapper;
        this.pointMapper = pointMapper;
        this.masteryMapper = masteryMapper;
        this.wrongQuestionMapper = wrongQuestionMapper;
        this.diagnosisMapper = diagnosisMapper;
        this.feynmanRecordMapper = feynmanRecordMapper;
        this.cycleMapper = cycleMapper;
        this.guidanceClient = guidanceClient;
        this.redis = redis;
        this.json = json;
        this.clock = clock == null ? MasteryRetentionPolicy.DEFAULT_CLOCK : clock;
        this.cacheClient = cacheClient != null ? cacheClient : (redis == null ? null : new RedisCacheClient(redis, json, true));
        this.analysisMapper = analysisMapper;
        this.transactionTemplate = transactionTemplate;
        this.evaluationMapper = evaluationMapper;
    }

    @Transactional
    public FeynmanRecordResponse recordFeynman(long userId, FeynmanRecordRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求体不能为空");
        }
        KnowledgePointEntity targetPoint = resolveEnabledKnowledgePoint(
                request.knowledgePointId(), request.knowledgePointName(), request.courseId());
        double score = CognitiveStateCalculator.computeFeynmanComprehensionScore(
                request.coveredCount(), request.missingCount(), request.misconceptionCount());

        LocalDateTime now = LocalDateTime.now(clock);
        FeynmanDiagnosisRecordEntity entity = new FeynmanDiagnosisRecordEntity();
        entity.setUserId(userId);
        entity.setKnowledgePointId(targetPoint.getId());
        entity.setCoveredCount(request.coveredCount());
        entity.setMissingCount(request.missingCount());
        entity.setMisconceptionCount(request.misconceptionCount());
        entity.setComprehensionScore(BigDecimal.valueOf(score));
        entity.setCreatedAt(now);
        feynmanRecordMapper.insert(entity);

        if (cycleMapper != null && targetPoint.getCourseId() != null) {
            cycleMapper.update(null, new UpdateWrapper<CognitiveDiagnosisCycleEntity>()
                    .eq("user_id", userId)
                    .eq("course_id", targetPoint.getCourseId())
                    .eq("status", "ACTIVE")
                    .set("guidance_json", "")
                    .set("updated_at", now));
        }

        evictUserRecommendationCache(userId);

        return new FeynmanRecordResponse(
                entity.getId(),
                targetPoint.getId(),
                targetPoint.getName(),
                score,
                now
        );
    }

    public GoalSkillGapResponse planGoalSkillGap(long userId, GoalSkillGapRequest request) {
        CourseEntity course = resolveTargetCourse(request == null ? null : request.courseId());
        List<NodeState> states = computeCourseStates(userId, course.getId());
        return GoalSkillGapPlanner.plan(states, request);
    }

    public LearningPathwayResponse learningPathway(
            long userId,
            Long requestedCourseId,
            boolean refreshGuidance,
            String authorization
    ) {
        CourseEntity course = resolveTargetCourse(requestedCourseId);
        List<NodeState> states = computeCourseStates(userId, course.getId());
        ProfileResult profile = LearnerProfileClassifier.classify(states);
        PlannedPathway planned = KnowledgePathPlanner.plan(states, profile);
        String plannedStepsJson = writeJson(planned.steps());

        CognitiveDiagnosisCycleEntity active = findLatestCycle(userId, course.getId(), "ACTIVE");
        List<String> recentErrorTypes = loadRecentErrorTypes(userId, course.getId());

        PersistedCycle persisted;
        if (active == null) {
            GuidanceResult generatedGuidance = guidanceClient.generate(
                    authorization, profile, planned.steps(), planned.rankedWeakNodes(), recentErrorTypes);
            String generatedGuidanceJson = writeJson(generatedGuidance);
            persisted = executeInTx(() -> {
                CognitiveDiagnosisCycleEntity existingActive = findLatestCycle(userId, course.getId(), "ACTIVE");
                if (existingActive == null) {
                    CognitiveDiagnosisCycleEntity created = createCycleRecord(
                            userId, course.getId(), profile, planned.steps(), generatedGuidance);
                    bumpTeachingDashboardAfterCommit();
                    return new PersistedCycle(created, generatedGuidance);
                }
                return syncActiveCycleIfNeeded(
                        existingActive, profile, plannedStepsJson, generatedGuidance, generatedGuidanceJson, refreshGuidance);
            });
        } else {
            GuidanceResult cached = readGuidance(active.getGuidanceJson());
            boolean pathOrProfileChanged = !Objects.equals(active.getProfileType(), profile.profileType())
                    || !Objects.equals(active.getRecommendedPathJson(), plannedStepsJson);
            boolean needRefresh = refreshGuidance || cached == null || pathOrProfileChanged;
            GuidanceResult resolvedGuidance = needRefresh
                    ? guidanceClient.generate(authorization, profile, planned.steps(), planned.rankedWeakNodes(), recentErrorTypes)
                    : cached;
            String resolvedGuidanceJson = writeJson(resolvedGuidance);

            boolean changed = needRefresh
                    || !Objects.equals(active.getProfileType(), profile.profileType())
                    || !Objects.equals(active.getRecommendedPathJson(), plannedStepsJson)
                    || !Objects.equals(active.getGuidanceJson(), resolvedGuidanceJson);

            if (!changed) {
                persisted = new PersistedCycle(active, resolvedGuidance);
            } else {
                final long expectedActiveId = active.getId();
                persisted = executeInTx(() -> {
                    CognitiveDiagnosisCycleEntity current = findLatestCycle(userId, course.getId(), "ACTIVE");
                    if (current == null) {
                        CognitiveDiagnosisCycleEntity created = createCycleRecord(
                                userId, course.getId(), profile, planned.steps(), resolvedGuidance);
                        bumpTeachingDashboardAfterCommit();
                        return new PersistedCycle(created, resolvedGuidance);
                    }
                    boolean forceUpdateGuidance = needRefresh || !Objects.equals(current.getId(), expectedActiveId);
                    return syncActiveCycleIfNeeded(
                            current, profile, plannedStepsJson, resolvedGuidance, resolvedGuidanceJson, forceUpdateGuidance);
                });
            }
        }

        return buildPathwayResponse(userId, course, states, profile, planned, persisted.guidance(), persisted.cycle());
    }

    public LearningPathwayResponse startNewCycle(long userId, Long requestedCourseId, String authorization) {
        CourseEntity course = resolveTargetCourse(requestedCourseId);
        List<NodeState> states = computeCourseStates(userId, course.getId());
        ProfileResult profile = LearnerProfileClassifier.classify(states);
        PlannedPathway planned = KnowledgePathPlanner.plan(states, profile);
        List<String> recentErrorTypes = loadRecentErrorTypes(userId, course.getId());

        // 严格在无事务状态下调用外部 LLM，待响应完成后再进入短事务切换周期，杜绝先锁表再等慢 IO
        GuidanceResult guidance = guidanceClient.generate(
                authorization, profile, planned.steps(), planned.rankedWeakNodes(), recentErrorTypes);

        CognitiveDiagnosisCycleEntity active = executeInTx(() -> {
            cycleMapper.supersedeActiveCycles(userId, course.getId());
            CognitiveDiagnosisCycleEntity created = createCycleRecord(userId, course.getId(), profile, planned.steps(), guidance);
            evictUserRecommendationCache(userId);
            return created;
        });

        return buildPathwayResponse(userId, course, states, profile, planned, guidance, active);
    }

    private PersistedCycle syncActiveCycleIfNeeded(
            CognitiveDiagnosisCycleEntity current,
            ProfileResult profile,
            String plannedStepsJson,
            GuidanceResult candidateGuidance,
            String candidateGuidanceJson,
            boolean forceUpdateGuidance
    ) {
        GuidanceResult existingGuidance = readGuidance(current.getGuidanceJson());
        GuidanceResult effectiveGuidance = (forceUpdateGuidance || existingGuidance == null)
                ? candidateGuidance : existingGuidance;
        String effectiveGuidanceJson = (forceUpdateGuidance || existingGuidance == null)
                ? candidateGuidanceJson : current.getGuidanceJson();

        boolean needsUpdate = !Objects.equals(current.getProfileType(), profile.profileType())
                || !Objects.equals(current.getRecommendedPathJson(), plannedStepsJson)
                || !Objects.equals(current.getGuidanceJson(), effectiveGuidanceJson);
        if (!needsUpdate) {
            return new PersistedCycle(current, effectiveGuidance);
        }

        current.setProfileType(profile.profileType());
        current.setRecommendedPathJson(plannedStepsJson);
        current.setGuidanceJson(effectiveGuidanceJson);
        current.setUpdatedAt(LocalDateTime.now(clock));
        cycleMapper.updateById(current);
        bumpTeachingDashboardAfterCommit();
        return new PersistedCycle(current, effectiveGuidance);
    }

    private LearningPathwayResponse buildPathwayResponse(
            long userId,
            CourseEntity course,
            List<NodeState> states,
            ProfileResult profile,
            PlannedPathway planned,
            GuidanceResult guidance,
            CognitiveDiagnosisCycleEntity active
    ) {
        CognitiveDiagnosisCycleEntity latestCompleted = findLatestCycle(userId, course.getId(), "COMPLETED");
        RediagnosisReport latestReport = latestCompleted == null
                ? null
                : readRediagnosis(latestCompleted.getRediagnosisStateJson());

        CycleSummaryView cycleView = new CycleSummaryView(
                active.getId(),
                active.getStatus(),
                CognitiveStateCalculator.WEAK_THRESHOLD_PERCENT,
                active.getCreatedAt(),
                latestCompleted != null ? latestCompleted.getRediagnosedAt() : null,
                latestCompleted != null && latestCompleted.getAverageGain() != null
                        ? latestCompleted.getAverageGain().doubleValue() : null,
                latestCompleted != null && latestCompleted.getResolvedWeakCount() != null
                        ? latestCompleted.getResolvedWeakCount() : 0,
                latestReport
        );

        return new LearningPathwayResponse(
                course.getId(),
                course.getName(),
                CognitiveStateCalculator.WEAK_THRESHOLD_PERCENT,
                profile,
                states,
                planned.rankedWeakNodes(),
                planned.steps(),
                planned.cycleDetected(),
                guidance,
                cycleView,
                planned.prunedMasteredCount(),
                planned.estimatedSavedMinutes(),
                buildChapterSummaries(course.getId(), states)
        );
    }

    private List<ChapterMasterySummary> buildChapterSummaries(long courseId, List<NodeState> states) {
        if (states == null || states.isEmpty()) {
            return List.of();
        }
        Map<Long, CourseChapterRow> chapterMeta = new HashMap<>();
        List<CourseChapterRow> rows = diagnosisMapper.courseChaptersByCourse(courseId);
        if (rows != null) {
            for (CourseChapterRow row : rows) {
                if (row != null && row.chapterId() != null) {
                    chapterMeta.put(row.chapterId(), row);
                }
            }
        }
        Map<Long, List<NodeState>> grouped = new LinkedHashMap<>();
        for (NodeState state : states) {
            long cid = state.chapterId() == null ? 0L : state.chapterId();
            grouped.computeIfAbsent(cid, k -> new ArrayList<>()).add(state);
        }
        List<ChapterMasterySummary> summaries = new ArrayList<>();
        int fallbackSeq = 1;
        for (Map.Entry<Long, List<NodeState>> entry : grouped.entrySet()) {
            long cid = entry.getKey();
            List<NodeState> chapterStates = entry.getValue();
            CourseChapterRow meta = chapterMeta.get(cid);
            String chapterName;
            int sortOrder;
            if (meta != null) {
                chapterName = (meta.chapterName() == null || meta.chapterName().isBlank())
                        ? "第 " + fallbackSeq + " 章"
                        : meta.chapterName();
                sortOrder = meta.sortOrder() == null ? fallbackSeq : meta.sortOrder();
            } else if (cid == 0L) {
                chapterName = "未分章节";
                sortOrder = Integer.MAX_VALUE;
            } else {
                chapterName = "第 " + fallbackSeq + " 章";
                sortOrder = fallbackSeq;
            }
            int total = chapterStates.size();
            int mastered = (int) chapterStates.stream().filter(s -> !s.weak()).count();
            double avg = round1(chapterStates.stream().mapToDouble(NodeState::thetaPercent).average().orElse(0.0));
            summaries.add(new ChapterMasterySummary(cid, chapterName, sortOrder, mastered, total, avg));
            fallbackSeq++;
        }
        summaries.sort(Comparator.comparingInt(ChapterMasterySummary::sortOrder)
                .thenComparingLong(ChapterMasterySummary::chapterId));
        return summaries;
    }

    private <T> T executeInTx(Supplier<T> action) {
        if (transactionTemplate != null) {
            return transactionTemplate.execute(status -> action.get());
        }
        return action.get();
    }

    @Transactional
    public RediagnosisReport rediagnose(long userId, long cycleId) {
        CognitiveDiagnosisCycleEntity cycle = cycleMapper.selectById(cycleId);
        if (cycle == null || cycle.getUserId() == null || cycle.getUserId() != userId) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "认知诊断闭环周期不存在");
        }
        if ("SUPERSEDED".equals(cycle.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该诊断周期已被新周期替代，请刷新查看最新路径");
        }
        if ("COMPLETED".equals(cycle.getStatus())) {
            RediagnosisReport archived = readRediagnosis(cycle.getRediagnosisStateJson());
            if (archived != null) {
                return archived;
            }
        }

        List<NodeState> currentStates = computeCourseStates(userId, cycle.getCourseId());
        Map<Long, NodeState> currentByPoint = new LinkedHashMap<>();
        for (NodeState s : currentStates) {
            currentByPoint.put(s.knowledgePointId(), s);
        }

        List<InitialNodeSnapshot> baselineSnapshots = readInitialSnapshots(cycle.getInitialStateJson());
        if (baselineSnapshots.isEmpty()) {
            List<PathNodePlan> fallbackSteps = readPathSteps(cycle.getRecommendedPathJson());
            baselineSnapshots = fallbackSteps.stream()
                    .map(s -> new InitialNodeSnapshot(
                            s.knowledgePointId(), s.name(), s.thetaPercent(), s.actionType()))
                    .toList();
        }

        List<RediagnosisNodeDelta> deltas = new ArrayList<>();
        int resolvedCount = 0;
        double deltaSum = 0.0;

        for (InitialNodeSnapshot base : baselineSnapshots) {
            NodeState current = currentByPoint.get(base.knowledgePointId());
            if (current == null) continue;

            double before = round1(base.initialThetaPercent());
            double after = current.thetaPercent();
            double delta = round1(after - before);
            deltaSum += delta;

            String outcome;
            String outcomeLabel;
            String adjustedActionLabel;
            String adjustedResource;
            String adjustedRoute;
            String explanation;

            if (after >= CognitiveStateCalculator.WEAK_THRESHOLD_PERCENT) {
                resolvedCount++;
                outcome = "RESOLVED";
                outcomeLabel = "已达标（移出薄弱集）";
                adjustedActionLabel = "间隔复习巩固";
                adjustedResource = "已突破 60% 达标线，转入概念闪卡/间隔复习保持记忆";
                adjustedRoute = "/flashcards?courseId=" + current.courseId();
                explanation = "掌握度从 " + before + "% 提升至 " + after + "%（+" + delta + "%），已移出当前薄弱集合。";
            } else if (delta < 5.0) {
                outcome = "NEEDS_REINFORCEMENT";
                outcomeLabel = "二次强化微调";
                SwitchedResource switched = switchReinforcementResource(base.initialActionType(), current);
                adjustedActionLabel = switched.label();
                adjustedResource = switched.resource();
                adjustedRoute = switched.route();
                explanation = "本次增幅（" + (delta >= 0 ? "+" : "") + delta + "%）暂不显著且仍低于 60%，系统已切换学习资源类型进行二次强化。";
            } else {
                outcome = "IMPROVING";
                outcomeLabel = "稳步提升中";
                adjustedActionLabel = "继续靶向巩固";
                adjustedResource = "专项练习巩固「" + current.name() + "」薄弱小题";
                adjustedRoute = "/practice?knowledgePointId=" + current.knowledgePointId();
                explanation = "掌握度已提升 +" + delta + "%，建议再完成 1 轮针对练习突破 60% 达标线。";
            }

            deltas.add(new RediagnosisNodeDelta(
                    current.knowledgePointId(),
                    current.name(),
                    before,
                    after,
                    delta,
                    outcome,
                    outcomeLabel,
                    adjustedActionLabel,
                    adjustedResource,
                    adjustedRoute,
                    explanation
            ));
        }

        double averageGain = deltas.isEmpty() ? 0.0 : round2(deltaSum / deltas.size());
        LocalDateTime now = LocalDateTime.now(clock);
        String summary = deltas.isEmpty()
                ? "当前周期暂无可比对的目标知识点。"
                : String.format(Locale.ROOT,
                "共再诊断 %d 个核心目标节点：%d 个已达到 60%% 以上并移出薄弱集，平均掌握度变化 %s%.1f%%。",
                deltas.size(), resolvedCount, averageGain >= 0 ? "+" : "", averageGain);

        RediagnosisReport report = new RediagnosisReport(
                cycle.getId(),
                now,
                averageGain,
                resolvedCount,
                deltas.size(),
                summary,
                deltas
        );

        cycle.setStatus("COMPLETED");
        cycle.setAverageGain(BigDecimal.valueOf(averageGain));
        cycle.setResolvedWeakCount(resolvedCount);
        cycle.setRediagnosedAt(now);
        cycle.setUpdatedAt(now);
        cycle.setRediagnosisStateJson(writeJson(report));
        cycleMapper.updateById(cycle);

        evictUserRecommendationCache(userId);
        return report;
    }

    private SwitchedResource switchReinforcementResource(String previousAction, NodeState node) {
        String entity = node.graphEntity() != null && !node.graphEntity().isBlank()
                ? node.graphEntity() : node.name();
        String encodedEntity = URLEncoder.encode(entity, StandardCharsets.UTF_8);

        if ("TARGETED_PRACTICE".equals(previousAction) || "WRONG_BOOK_PRACTICE".equals(previousAction)) {
            if (node.microLessonId() != null) {
                String microLessonRoute = node.sectionId() != null
                        ? "/micro-lessons?courseId=" + node.courseId() + "&sectionId=" + node.sectionId()
                        : "/micro-lessons?courseId=" + node.courseId();
                return new SwitchedResource(
                        "切换：证据微课精学",
                        "已发布证据微课：" + safeTitle(node.microLessonTitle(), node.name()) + "（补充理论理解）",
                        microLessonRoute
                );
            }
            return new SwitchedResource(
                    "切换：费曼自检复述",
                    "先用自己的话复述「" + node.name() + "」核心关联，排查概念误区",
                    "/tutor?activity=feynman&entity=" + encodedEntity + "&courseId=" + node.courseId()
            );
        }
        if ("READ_SECTION".equals(previousAction) || "STUDY_MICRO_LESSON".equals(previousAction)) {
            return new SwitchedResource(
                    "切换：图谱探索+费曼自检",
                    "结合知识图谱查看前置关联并在费曼自检区复述核心逻辑",
                    "/tutor?activity=feynman&entity=" + encodedEntity + "&courseId=" + node.courseId()
            );
        }
        return new SwitchedResource(
                "切换：专项靶向练习",
                "围绕「" + node.name() + "」做题巩固并强化错因排查",
                "/practice?knowledgePointId=" + node.knowledgePointId()
        );
    }

    private CognitiveDiagnosisCycleEntity createCycleRecord(
            long userId,
            long courseId,
            ProfileResult profile,
            List<PathNodePlan> steps,
            GuidanceResult guidance
    ) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<InitialNodeSnapshot> initial = steps.stream()
                .map(s -> new InitialNodeSnapshot(s.knowledgePointId(), s.name(), s.thetaPercent(), s.actionType()))
                .toList();

        CognitiveDiagnosisCycleEntity entity = new CognitiveDiagnosisCycleEntity();
        entity.setUserId(userId);
        entity.setCourseId(courseId);
        entity.setProfileType(profile.profileType());
        entity.setStatus("ACTIVE");
        entity.setThresholdScore(BigDecimal.valueOf(CognitiveStateCalculator.WEAK_THRESHOLD_PERCENT));
        entity.setInitialStateJson(writeJson(initial));
        entity.setRecommendedPathJson(writeJson(steps));
        entity.setGuidanceJson(writeJson(guidance));
        entity.setResolvedWeakCount(0);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        cycleMapper.insert(entity);
        return entity;
    }

    private List<NodeState> computeCourseStates(long userId, long courseId) {
        List<KnowledgePointEntity> points = pointMapper.selectList(
                new QueryWrapper<KnowledgePointEntity>()
                        .eq("course_id", courseId)
                        .eq("enabled", true)
                        .orderByAsc("sort_order", "id"));

        Map<Long, List<DifficultyAttemptRow>> attemptsByPoint = new HashMap<>();
        for (DifficultyAttemptRow row : diagnosisMapper.difficultyAttemptsByUser(userId, courseId)) {
            if (row.knowledgePointId() != null) {
                attemptsByPoint.computeIfAbsent(row.knowledgePointId(), k -> new ArrayList<>()).add(row);
            }
        }

        Map<Long, KnowledgeMasteryEntity> masteryByPoint = new HashMap<>();
        for (KnowledgeMasteryEntity m : masteryMapper.selectList(
                new QueryWrapper<KnowledgeMasteryEntity>().eq("user_id", userId))) {
            if (m.getKnowledgePointId() != null) {
                masteryByPoint.put(m.getKnowledgePointId(), m);
            }
        }

        Map<Long, LatestFeynmanRow> feynmanByPoint = new HashMap<>();
        for (LatestFeynmanRow row : diagnosisMapper.latestFeynmanByUser(userId, courseId)) {
            if (row.knowledgePointId() != null) {
                feynmanByPoint.put(row.knowledgePointId(), row);
            }
        }

        Map<Long, Integer> unmasteredWrongByPoint = new HashMap<>();
        for (Map<String, Object> row : wrongQuestionMapper.countByKnowledgePoint(userId)) {
            Number id = (Number) row.get("knowledgePointId");
            Number count = (Number) row.get("wrongCount");
            if (id != null && count != null) {
                unmasteredWrongByPoint.put(id.longValue(), count.intValue());
            }
        }

        Map<Long, Long> highDiffErrorsByPoint = new HashMap<>();
        for (var row : diagnosisMapper.highDifficultyErrorsByUser(userId, courseId)) {
            if (row.knowledgePointId() != null && row.errorCount() != null) {
                highDiffErrorsByPoint.put(row.knowledgePointId(), row.errorCount());
            }
        }

        Map<Long, SectionResourceRow> resourcesByPoint = new HashMap<>();
        for (SectionResourceRow row : diagnosisMapper.sectionResourcesByCourse(courseId, userId)) {
            if (row.knowledgePointId() != null) {
                resourcesByPoint.put(row.knowledgePointId(), row);
            }
        }

        Map<Long, FlashcardStateRow> flashcardByPoint = new HashMap<>();
        for (FlashcardStateRow row : diagnosisMapper.flashcardStatesByUser(userId, courseId, LocalDateTime.now(clock))) {
            if (row.knowledgePointId() != null) {
                flashcardByPoint.put(row.knowledgePointId(), row);
            }
        }

        return CognitiveStateCalculator.computeStates(
                points,
                attemptsByPoint,
                masteryByPoint,
                feynmanByPoint,
                unmasteredWrongByPoint,
                highDiffErrorsByPoint,
                resourcesByPoint,
                flashcardByPoint,
                json,
                clock
        );
    }

    private CourseEntity resolveTargetCourse(Long requestedCourseId) {
        if (requestedCourseId != null) {
            CourseEntity course = courseMapper.selectById(requestedCourseId);
            if (course == null || !Boolean.TRUE.equals(course.getEnabled())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "课程不存在或已停用");
            }
            return course;
        }
        CourseEntity first = courseMapper.selectOne(
                new QueryWrapper<CourseEntity>().eq("enabled", true).orderByAsc("id").last("LIMIT 1"));
        if (first == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "当前暂无可用课程");
        }
        return first;
    }

    private KnowledgePointEntity resolveEnabledKnowledgePoint(Long id, String name, Long courseId) {
        if (id != null) {
            KnowledgePointEntity point = pointMapper.selectById(id);
            if (point == null || !Boolean.TRUE.equals(point.getEnabled())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "知识点不存在或已停用");
            }
            CourseEntity course = courseMapper.selectById(point.getCourseId());
            if (course == null || !Boolean.TRUE.equals(course.getEnabled())) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "所属课程不存在或已停用");
            }
            return point;
        }

        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供知识点 ID 或名称");
        }
        List<CourseEntity> enabledCourses = courseMapper.selectList(
                new QueryWrapper<CourseEntity>().eq("enabled", true).orderByAsc("id"));
        List<Long> enabledCourseIds = enabledCourses.stream()
                .map(CourseEntity::getId)
                .filter(cid -> courseId == null || courseId.equals(cid))
                .toList();
        if (enabledCourseIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "所属课程不存在或已停用");
        }

        List<KnowledgePointEntity> candidates = pointMapper.selectList(
                new QueryWrapper<KnowledgePointEntity>()
                        .in("course_id", enabledCourseIds)
                        .eq("enabled", true)
                        .orderByAsc("course_id", "sort_order", "id"));

        String normalizedTarget = normalizeName(trimmed);
        for (KnowledgePointEntity kp : candidates) {
            if (normalizeName(kp.getName()).equals(normalizedTarget)
                    || normalizeName(kp.getGraphEntity()).equals(normalizedTarget)) {
                return kp;
            }
        }
        for (KnowledgePointEntity kp : candidates) {
            if (normalizeName(kp.getName()).contains(normalizedTarget)
                    || normalizeName(kp.getGraphEntity()).contains(normalizedTarget)) {
                return kp;
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未匹配到启用的课程知识点：" + trimmed);
    }

    private CognitiveDiagnosisCycleEntity findLatestCycle(long userId, long courseId, String status) {
        return cycleMapper.selectOne(new QueryWrapper<CognitiveDiagnosisCycleEntity>()
                .eq("user_id", userId)
                .eq("course_id", courseId)
                .eq("status", status)
                .orderByDesc("id")
                .last("LIMIT 1"));
    }

    private List<String> loadRecentErrorTypes(long userId, Long courseId) {
        if (analysisMapper == null) return List.of();
        try {
            List<WrongQuestionAnalysisMapper.ErrorTypeCount> counts = analysisMapper.findRecentUnmasteredErrorTypes(userId, courseId);
            if (counts == null || counts.isEmpty()) return List.of();
            return counts.stream()
                    .filter(c -> c.errorType() != null && !c.errorType().isBlank())
                    .map(c -> c.errorType() + "(" + (c.cnt() == null ? 1 : c.cnt()) + "次)")
                    .toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private void bumpTeachingDashboardAfterCommit() {
        if (cacheClient == null) return;
        cacheClient.runAfterCommit(() -> cacheClient.bumpVersion(RedisKeys.teachingDashboardVersion()));
    }

    /**
     * 面向 AI 助教双通道元认知支架（LAS-SRL）的轻量化脱敏学情与近期主观负荷信号。
     * 严格使用单键 Redis 缓存（slp:diag:scaffold:{userId}, TTL 120s），绝不读取任何题目标准答案或解析。
     */
    public LearnerScaffoldSignal learnerScaffoldSignal(long userId, String focusEntity, Long requestedCourseId) {
        String cacheKey = RedisKeys.learnerScaffoldSignal(userId);
        CachedScaffoldProfile cached = readCachedScaffoldProfile(cacheKey);
        CachedScaffoldProfile profile;
        if (cached != null && (requestedCourseId == null || Objects.equals(requestedCourseId, cached.courseId()))) {
            profile = cached;
        } else {
            CourseEntity course = resolveTargetCourse(requestedCourseId);
            List<NodeState> states = computeCourseStates(userId, course.getId());
            ProfileResult profileResult = LearnerProfileClassifier.classify(states);
            Map<Long, NodeState> stateById = new HashMap<>();
            for (NodeState state : states) {
                if (state.knowledgePointId() != null) {
                    stateById.put(state.knowledgePointId(), state);
                }
            }
            List<CachedNodeSummary> summaries = new ArrayList<>(states.size());
            for (NodeState s : states) {
                boolean prereqBlocked = false;
                if (s.prerequisiteIds() != null) {
                    for (Long pid : s.prerequisiteIds()) {
                        NodeState pre = stateById.get(pid);
                        if (pre != null && !pre.unlockReady()) {
                            prereqBlocked = true;
                            break;
                        }
                    }
                }
                summaries.add(new CachedNodeSummary(
                        s.name(),
                        s.graphEntity(),
                        round2(s.effectiveMasteryPercent()),
                        s.reviewUrgency(),
                        s.attemptCount(),
                        s.unmasteredWrongCount(),
                        s.sectionCompleted(),
                        prereqBlocked
                ));
            }
            List<String> topMisconceptions = loadTopMisconceptionTags(userId, course.getId());
            boolean highLoadAlert = loadRecentHighLoadAlert(userId);
            profile = new CachedScaffoldProfile(
                    course.getId(),
                    profileResult.profileType(),
                    profileResult.profileLabel(),
                    summaries,
                    topMisconceptions,
                    highLoadAlert
            );
            if (requestedCourseId == null || cached == null) {
                writeCachedScaffoldProfile(cacheKey, profile);
            }
        }
        return projectScaffoldSignal(profile, focusEntity);
    }

    private LearnerScaffoldSignal projectScaffoldSignal(CachedScaffoldProfile profile, String focusEntity) {
        CachedNodeSummary matched = findFocusNode(profile.nodes(), focusEntity);
        String focusName = matched != null ? matched.name() : (focusEntity == null || focusEntity.isBlank() ? null : focusEntity.strip());
        Double masteryRatio = null;
        boolean prereqBlocked = false;
        String autonomy;
        if (matched != null) {
            masteryRatio = round2(Math.max(0.0, Math.min(1.0, matched.effectiveMasteryPercent() / 100.0)));
            prereqBlocked = matched.prerequisiteBlocked();
            boolean isRed = prereqBlocked
                    || (matched.attemptCount() == 0 && !matched.sectionCompleted())
                    || (matched.effectiveMasteryPercent() < 40.0 && matched.unmasteredWrongCount() >= 2 && !matched.sectionCompleted());
            if (isRed) {
                autonomy = "RED";
            } else if (matched.effectiveMasteryPercent() >= 75.0
                    && "FRESH".equalsIgnoreCase(matched.reviewUrgency())
                    && matched.unmasteredWrongCount() == 0) {
                autonomy = "GREEN";
            } else {
                autonomy = "YELLOW";
            }
        } else {
            double avgMasteryPct = profile.nodes().isEmpty()
                    ? 0.0
                    : profile.nodes().stream().mapToDouble(CachedNodeSummary::effectiveMasteryPercent).average().orElse(0.0);
            masteryRatio = profile.nodes().isEmpty() ? null : round2(Math.max(0.0, Math.min(1.0, avgMasteryPct / 100.0)));
            prereqBlocked = profile.nodes().stream().anyMatch(CachedNodeSummary::prerequisiteBlocked);
            if ("FOUNDATION_WEAK".equals(profile.profileType()) || "CRITICAL_CHAIN_WEAK".equals(profile.profileType())
                    || (profile.nodes().isEmpty() && "COLD_START".equals(profile.profileType()))) {
                autonomy = "RED";
            } else if ("STEADY_MASTERED".equals(profile.profileType()) && avgMasteryPct >= 75.0) {
                autonomy = "GREEN";
            } else {
                autonomy = "YELLOW";
            }
        }

        String hintIntensity;
        if (profile.recentHighLoadAlert() || "RED".equals(autonomy) || prereqBlocked) {
            hintIntensity = "HIGH_SUPPORT";
        } else if ("GREEN".equals(autonomy) && masteryRatio != null && masteryRatio >= 0.80 && !profile.recentHighLoadAlert()) {
            hintIntensity = "MINIMAL_FADE";
        } else {
            hintIntensity = "BALANCED";
        }

        List<String> basisParts = new ArrayList<>();
        if (masteryRatio != null) {
            basisParts.add("个人规则掌握度(" + Math.round(masteryRatio * 100) + "%)");
        } else {
            basisParts.add("画像(" + profile.profileLabel() + ")");
        }
        if (prereqBlocked) {
            basisParts.add("先修未稳固");
        }
        if (!profile.recentMisconceptionTags().isEmpty()) {
            basisParts.add("近期易错点标签(" + profile.recentMisconceptionTags().size() + "项)");
        }
        if (profile.recentHighLoadAlert()) {
            basisParts.add("近期较高主观负荷自评");
        }
        String signalBasis = "基于" + String.join("、", basisParts);

        return new LearnerScaffoldSignal(
                profile.profileType(),
                profile.profileLabel(),
                autonomy,
                focusName,
                masteryRatio,
                prereqBlocked,
                profile.recentMisconceptionTags(),
                profile.recentHighLoadAlert(),
                hintIntensity,
                signalBasis
        );
    }

    private static CachedNodeSummary findFocusNode(List<CachedNodeSummary> nodes, String focusEntity) {
        if (nodes == null || nodes.isEmpty() || focusEntity == null || focusEntity.isBlank()) {
            return null;
        }
        String target = normalizeName(focusEntity);
        if (target.isEmpty()) {
            return null;
        }
        for (CachedNodeSummary node : nodes) {
            if (normalizeName(node.name()).equals(target) || normalizeName(node.graphEntity()).equals(target)) {
                return node;
            }
        }
        for (CachedNodeSummary node : nodes) {
            String n = normalizeName(node.name());
            String g = normalizeName(node.graphEntity());
            if ((!n.isEmpty() && (n.contains(target) || target.contains(n)))
                    || (!g.isEmpty() && (g.contains(target) || target.contains(g)))) {
                return node;
            }
        }
        return null;
    }

    private List<String> loadTopMisconceptionTags(long userId, Long courseId) {
        if (analysisMapper == null) {
            return List.of();
        }
        try {
            List<WrongQuestionAnalysisMapper.ErrorTypeCount> counts =
                    analysisMapper.findRecentUnmasteredErrorTypes(userId, courseId);
            if (counts == null || counts.isEmpty()) {
                return List.of();
            }
            return counts.stream()
                    .filter(c -> c != null && c.errorType() != null && !c.errorType().isBlank())
                    .map(c -> c.errorType().strip())
                    .distinct()
                    .limit(2)
                    .toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private boolean loadRecentHighLoadAlert(long userId) {
        if (evaluationMapper == null) {
            return false;
        }
        try {
            List<EvaluationMapper.SessionRow> rows = evaluationMapper.listOwned(userId);
            if (rows == null || rows.isEmpty()) {
                return false;
            }
            for (EvaluationMapper.SessionRow row : rows) {
                if (row == null || row.getCompletedAt() == null) {
                    continue;
                }
                Integer effort = row.getPsychologicalEffort();
                CognitiveLoadCodec.CognitiveLoad3D cl = CognitiveLoadCodec.parse(row.getFeedback());
                return (effort != null && effort >= 7) || (cl.ecl() != null && cl.ecl() >= 5);
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private CachedScaffoldProfile readCachedScaffoldProfile(String cacheKey) {
        if (cacheClient == null) {
            return null;
        }
        try {
            return cacheClient.getString(cacheKey)
                    .filter(s -> !s.isBlank())
                    .map(raw -> json.readValue(raw, CachedScaffoldProfile.class))
                    .orElse(null);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void writeCachedScaffoldProfile(String cacheKey, CachedScaffoldProfile profile) {
        if (cacheClient == null || profile == null) {
            return;
        }
        try {
            cacheClient.setString(cacheKey, writeJson(profile), SCAFFOLD_SIGNAL_TTL);
        } catch (RuntimeException ignored) {
            // 缓存异常不阻断信号返回
        }
    }

    private void evictUserRecommendationCache(long userId) {
        if (cacheClient == null) return;
        cacheClient.runAfterCommit(() -> {
            String catalogVer = cacheClient.currentVersion(RedisKeys.catalogVersion());
            cacheClient.delete(
                    RedisKeys.recommendation(userId, catalogVer),
                    RedisKeys.dashboardOverview(userId, catalogVer),
                    RedisKeys.learnerScaffoldSignal(userId)
            );
            cacheClient.bumpVersion(RedisKeys.teachingDashboardVersion());
            cacheClient.bumpVersion(RedisKeys.userReportVersion(userId));
        });
    }

    private String writeJson(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (RuntimeException ex) {
            throw new IllegalStateException("序列化诊断状态失败", ex);
        }
    }

    private GuidanceResult readGuidance(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return json.readValue(raw, GuidanceResult.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private List<InitialNodeSnapshot> readInitialSnapshots(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<InitialNodeSnapshot> list = json.readValue(raw, new TypeReference<>() { });
            return list == null ? List.of() : list;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private List<PathNodePlan> readPathSteps(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            List<PathNodePlan> list = json.readValue(raw, new TypeReference<>() { });
            return list == null ? List.of() : list;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private RediagnosisReport readRediagnosis(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return json.readValue(raw, RediagnosisReport.class);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String normalizeName(String text) {
        return text == null ? "" : text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static String safeTitle(String title, String fallback) {
        return title == null || title.isBlank() ? fallback : title;
    }

    private static double round1(double v) { return Math.round(v * 10.0) / 10.0; }
    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }

    private record SwitchedResource(String label, String resource, String route) { }
    private record PersistedCycle(CognitiveDiagnosisCycleEntity cycle, GuidanceResult guidance) { }
    private record CachedNodeSummary(
            String name,
            String graphEntity,
            double effectiveMasteryPercent,
            String reviewUrgency,
            int attemptCount,
            int unmasteredWrongCount,
            boolean sectionCompleted,
            boolean prerequisiteBlocked
    ) { }
    private record CachedScaffoldProfile(
            Long courseId,
            String profileType,
            String profileLabel,
            List<CachedNodeSummary> nodes,
            List<String> recentMisconceptionTags,
            boolean recentHighLoadAlert
    ) {
        CachedScaffoldProfile {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            recentMisconceptionTags = recentMisconceptionTags == null ? List.of() : List.copyOf(recentMisconceptionTags);
        }
    }
}
