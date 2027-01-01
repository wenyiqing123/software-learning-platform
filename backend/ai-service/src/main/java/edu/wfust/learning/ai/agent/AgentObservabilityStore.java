package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.BulkheadDomainStat;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.CalibrationMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.CheckpointSteerMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.ContextCompactionMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.ContextOffloadMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.FaithfulnessMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.HitlMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.IntentStat;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.PedagogyLabStat;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.RecentTraceItem;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.RuntimeHealth;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.RuntimeResilienceMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.ScaffoldingMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.SubAgentStat;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.SummaryMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.ToolGovernanceMetrics;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.ToolStat;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteView;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerAction;
import edu.wfust.learning.ai.agent.runtime.ToolErrorCategory;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.pedagogy.MetacognitiveCalibrationEvaluator.CalibrationQuadrant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import jakarta.annotation.PreDestroy;

/**
 * 原生管理端「智能体观测台」聚合记录与脱敏存储：
 * - 所有采集仅包含去标识化会话标签、traceId、智能体/工具名、耗时、Token 与 HITL 终态分布；
 * - 可选通过严格 ACL 安全的 GET / SET EX 将脱敏聚合快照镜像到 Redis（键 slp:as:obs:overview）；
 * - 任何统计与 Redis 异常均安全隔离，绝不阻断学生问答、费曼评测或 HITL 审批主流程。
 */
@Service
public class AgentObservabilityStore {
    private static final Logger log = LoggerFactory.getLogger(AgentObservabilityStore.class);
    private static final int DURATION_WINDOW_SIZE = 512;
    private static final int TTFT_WINDOW_SIZE = 256;
    private static final int TOOL_DURATION_WINDOW_SIZE = 256;
    private static final String COMPLIANCE_NOTICE =
            "仅展示去标识化运行摘要、工具耗时与审批计数；不含后台约束模板文本、学生对话原文、附件载荷与题库答案。";

    private static final Map<String, String> SUBAGENT_LABELS = Map.of(
            "LearnerContextAnalyst", "学情诊断专员",
            "GraphEvidenceCoach", "图谱核查专员",
            "FeynmanDialogueAgent", "多轮费曼教练",
            "Iter2TripleExtractor", "iter2 三元组抽取专员",
            "CourseSyllabusPlanner", "课程大纲与草案规划师"
    );

    private static final Map<String, String> INTENT_LABELS = Map.of(
            TutorIntent.CONCEPT_QA.name(), TutorIntent.CONCEPT_QA.label(),
            TutorIntent.DOC_AUTHORING.name(), TutorIntent.DOC_AUTHORING.label(),
            TutorIntent.LOCAL_FILE_INSPECT.name(), TutorIntent.LOCAL_FILE_INSPECT.label(),
            TutorIntent.DIAGNOSIS_AND_PLAN.name(), TutorIntent.DIAGNOSIS_AND_PLAN.label(),
            TutorIntent.STUDY_ACTION_HITL.name(), TutorIntent.STUDY_ACTION_HITL.label(),
            TutorIntent.SOCRATIC_OR_FEYNMAN.name(), TutorIntent.SOCRATIC_OR_FEYNMAN.label()
    );

    private static final Map<String, String> TOOL_DISPLAY_LABELS = Map.ofEntries(
            Map.entry("retrieve_course_knowledge_graph", "检索课程知识图谱"),
            Map.entry("get_prerequisite_path", "查询先修依赖路径"),
            Map.entry("get_published_micro_lesson", "读取已发布微课"),
            Map.entry("get_student_mastery_map", "读取时间衰减掌握度"),
            Map.entry("get_cognitive_learning_pathway", "读取认知诊断路径"),
            Map.entry("get_wrong_book_summary", "读取错题薄弱摘要"),
            Map.entry("get_due_spaced_reviews", "读取到期复习队列"),
            Map.entry("get_today_study_plan", "读取今日学习计划"),
            Map.entry("get_learning_recommendations", "读取规则推荐列表"),
            Map.entry(HitlActionType.CREATE_LEARNING_NOTE.toolName(), "提议保存学习笔记"),
            Map.entry(HitlActionType.CREATE_FLASHCARD.toolName(), "提议加入记忆闪卡"),
            Map.entry(HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(), "提议追加学习计划"),
            Map.entry(HitlActionType.SCHEDULE_WRONG_REVIEW.toolName(), "提议优先错题复习"),
            Map.entry("workspace_write_file", "写入沙箱工作区文件"),
            Map.entry("workspace_patch_file", "局部修订沙箱工作区"),
            Map.entry("workspace_read_file", "读取沙箱工作区文件"),
            Map.entry("workspace_list_files", "查看工作区文件清单")
    );

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final SanitizedStudioBridge studioBridge;
    private final Clock clock;
    private final AgentObservabilitySnapshotCodec snapshotCodec = new AgentObservabilitySnapshotCodec(
            new ObjectMapper().configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, false)
    );
    private final Object lock = new Object();
    private final AtomicBoolean snapshotLoaded = new AtomicBoolean(false);
    private volatile long nextLoadRetryEpochMs = 0L;
    private final AtomicLong lastPersistEpochMs = new AtomicLong(0L);
    private final AtomicBoolean persistScheduled = new AtomicBoolean(false);
    private final AtomicReference<PersistedSnapshot> pendingSnapshot = new AtomicReference<>();
    private final ReentrantLock redisWriteLock = new ReentrantLock();
    private final ScheduledExecutorService persistExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "obs-snapshot-flusher");
        t.setDaemon(true);
        return t;
    });

    private long totalRuns;
    private long successRuns;
    private long failedRuns;
    private long degradedRuns;
    private long durationSumMs;
    private long totalEstimatedTokens;
    private long socraticRuns;
    private long feynmanRuns;
    private long feynmanConvergedCount;
    private long parallelFanoutRuns;
    private long fanoutWallClockSumMs;
    private long workspaceFileOperations;
    private long routedRuns;
    private long prunedToolCallsTotal;
    private long planRuns;
    private final Deque<Long> durationSamples = new ArrayDeque<>();
    private final Deque<Long> ttftSamples = new ArrayDeque<>();

    private long totalProposals;
    private long pendingCount;
    private long approvedCount;
    private long rejectedCount;
    private long expiredCount;
    private long failedCount;

    private long preValidationRejects;
    private long transientErrors;
    private long validationErrors;
    private long fatalErrors;
    private long toolRetryAttempts;
    private long toolRetrySuccesses;
    private long loopDetections;
    private long circuitBreaks;
    private long offloadCount;
    private long offloadReadCount;
    private long totalOffloadedChars;
    private long compactionTriggeredCount;
    private long compactionDroppedMessagesTotal;
    private long compactionCharsBeforeTotal;
    private long compactionCharsAfterTotal;
    private long compactionAsyncRuns;
    private long compactionAsyncSuccesses;
    private long compactionAsyncFallbacks;
    private long checkpointSaves;
    private long steerAppendCount;
    private long steerRedirectCount;
    private long steerAbortCount;
    private long resumeAttempts;
    private long resumeSuccesses;
    private long scaffoldPlanningTurns;
    private long scaffoldMonitoringTurns;
    private long scaffoldAdjustingTurns;
    private long scaffoldFadedTurns;
    private long automationBiasInterceptions;
    private long completedPmaLoops;
    private long scaffoldLoadReducedTurns;
    private long scaffoldMisconceptionTargetedTurns;
    private long scaffoldExpertiseFastFadeTurns;
    private final Map<String, Long> scaffoldStageTransitions = new LinkedHashMap<>();
    private final Map<String, Long> scaffoldPedagogicalMoves = new LinkedHashMap<>();
    private long scaffoldSelfBridgedLoops;
    private long scaffoldBudgetBailoutLoops;
    private long scaffoldUserDirectSkipLoops;
    private long scaffoldConvergedLoopTurnsSum;
    private long scaffoldConvergedLoopCount;

    private long faithfulnessAuditedRuns;
    private long faithfulnessVerifiedRuns;
    private long faithfulnessCautionRuns;
    private long faithfulnessContradictionAlertRuns;
    private double faithfulnessEntailmentSum;
    private double faithfulnessContradictionSum;
    private double faithfulnessNetFidelitySum;
    private double faithfulnessCoverageSum;
    private long faithfulnessDirectionInversionCount;
    private long faithfulnessNegationConflictCount;
    private long faithfulnessQualifierOmittedCount;
    private long faithfulnessUnsupportedNumberCount;
    private long cragCorrectCount;
    private long cragAmbiguousCount;
    private long cragIncorrectRewrittenCount;
    private long cragIncorrectFallbackCount;
    private long patchTriggeredCount;
    private long patchEmittedCount;
    private long calibrationTotalChecks;
    private long calibrationCorrectCount;
    private long calibrationIllusionCount;
    private long calibrationUnderconfidentCount;
    private double calibrationAbsErrorSum;
    private double calibrationBrierSum;
    private long semanticCacheHits;
    private long semanticCacheMisses;
    private long pedagogyAuditedRuns;
    private long pedagogyPassedRuns;
    private long pedagogyScoreSum;
    private final Map<String, Long> pedagogyDimEarnedSum = new LinkedHashMap<>();
    private final Map<String, Long> pedagogyDimCount = new LinkedHashMap<>();
    private volatile AgentBulkheadDispatcher bulkheadDispatcher;

    private final Map<String, Long> subAgentInvocations = new LinkedHashMap<>();
    private final Map<String, Long> intentDistribution = new LinkedHashMap<>();
    private final Map<String, Long> stopReasonDistribution = new LinkedHashMap<>();
    private final Map<String, ToolAccumulator> toolAccumulators = new LinkedHashMap<>();
    private final Map<String, LabAccumulator> pedagogyLabAccumulators = new LinkedHashMap<>();
    private final AtomicLong totalPedagogyLabCalls = new AtomicLong(0L);
    private final Deque<RecentTraceItem> recentTraces = new ArrayDeque<>();

    @Autowired(required = false)
    public void setBulkheadDispatcher(AgentBulkheadDispatcher bulkheadDispatcher) {
        this.bulkheadDispatcher = bulkheadDispatcher;
    }

    @Autowired
    public AgentObservabilityStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider,
            SanitizedStudioBridge studioBridge
    ) {
        this(
                properties,
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                studioBridge,
                Clock.systemUTC()
        );
    }

    public AgentObservabilityStore() {
        this(new AgentScopeProperties(), (StringRedisTemplate) null, null, Clock.systemUTC());
    }

    public AgentObservabilityStore(
            AgentScopeProperties properties,
            StringRedisTemplate redisTemplate,
            SanitizedStudioBridge studioBridge,
            Clock clock
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redisTemplate = redisTemplate;
        this.studioBridge = studioBridge == null
                ? new SanitizedStudioBridge(this.properties)
                : studioBridge;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    /**
     * 记录一次多智能体自由问答 / 苏格拉底引导执行结果（异常全隔离）。
     */
    public void recordTutorRun(
            String traceId,
            String userId,
            String sessionId,
            String activityType,
            String engine,
            boolean socraticMode,
            long durationMs,
            long estimatedTokens,
            String outcomeStatus,
            List<AgentTraceStep> steps,
            List<HitlProposalModels.HitlProposalView> proposalsCreated
    ) {
        recordTutorRun(
                traceId, userId, sessionId, activityType, engine, socraticMode,
                durationMs, estimatedTokens, outcomeStatus, steps, proposalsCreated,
                null, null
        );
    }

    public void recordTutorRun(
            String traceId,
            String userId,
            String sessionId,
            String activityType,
            String engine,
            boolean socraticMode,
            long durationMs,
            long estimatedTokens,
            String outcomeStatus,
            List<AgentTraceStep> steps,
            List<HitlProposalModels.HitlProposalView> proposalsCreated,
            IntentRouteView intentRoute,
            ExecutionPlanView executionPlan
    ) {
        recordTutorRun(
                traceId, userId, sessionId, activityType, engine, socraticMode,
                durationMs, estimatedTokens, outcomeStatus, steps, proposalsCreated,
                intentRoute, executionPlan, null, null
        );
    }

    public void recordTutorRun(
            String traceId,
            String userId,
            String sessionId,
            String activityType,
            String engine,
            boolean socraticMode,
            long durationMs,
            long estimatedTokens,
            String outcomeStatus,
            List<AgentTraceStep> steps,
            List<HitlProposalModels.HitlProposalView> proposalsCreated,
            IntentRouteView intentRoute,
            ExecutionPlanView executionPlan,
            String runId,
            String stopReason
    ) {
        recordTutorRun(traceId, userId, sessionId, activityType, engine, socraticMode,
                durationMs, estimatedTokens, outcomeStatus, steps, proposalsCreated,
                intentRoute, executionPlan, runId, stopReason, null);
    }

    public void recordTutorRun(
            String traceId,
            String userId,
            String sessionId,
            String activityType,
            String engine,
            boolean socraticMode,
            long durationMs,
            long estimatedTokens,
            String outcomeStatus,
            List<AgentTraceStep> steps,
            List<HitlProposalModels.HitlProposalView> proposalsCreated,
            IntentRouteView intentRoute,
            ExecutionPlanView executionPlan,
            String runId,
            String stopReason,
            String scaffoldTransition
    ) {
        try {
            ensureSnapshotLoaded();
            long cleanDuration = Math.max(0L, durationMs);
            long cleanTokens = Math.max(0L, estimatedTokens);
            String cleanStatus = normalizeStatus(outcomeStatus);
            String cleanEngine = SanitizedStudioBridge.scrubLine(
                    engine == null || engine.isBlank() ? TutorAgentOrchestrator.ENGINE_NAME : engine, 32);
            String cleanActivity = SanitizedStudioBridge.scrubLine(
                    activityType == null || activityType.isBlank() ? "TUTOR_STREAM" : activityType, 32);
            String anonTag = anonymizeSessionTag(userId, sessionId);
            String cleanTraceId = SanitizedStudioBridge.scrubLine(traceId, 64);
            String routedIntent = intentRoute == null ? null : SanitizedStudioBridge.scrubLine(intentRoute.intent(), 40);
            String routeSource = intentRoute == null ? null : SanitizedStudioBridge.scrubLine(intentRoute.source(), 24);
            Integer prunedCount = intentRoute == null ? null : Math.max(0, intentRoute.prunedToolCount());
            String planStatus = executionPlan == null ? null : SanitizedStudioBridge.scrubLine(executionPlan.status(), 24);

            Set<String> delegated = new LinkedHashSet<>();
            int toolCount = 0;

            PersistedSnapshot snapshotToPersist;
            RecentTraceItem traceItem;

            synchronized (lock) {
                totalRuns++;
                if ("SUCCESS".equals(cleanStatus)) {
                    successRuns++;
                } else if ("DEGRADED".equals(cleanStatus)) {
                    degradedRuns++;
                } else {
                    failedRuns++;
                }
                if (socraticMode) {
                    socraticRuns++;
                }
                durationSumMs += cleanDuration;
                totalEstimatedTokens += cleanTokens;
                appendBoundedSample(durationSamples, cleanDuration, DURATION_WINDOW_SIZE);

                if (intentRoute != null) {
                    routedRuns++;
                    prunedToolCallsTotal += Math.max(0, intentRoute.prunedToolCount());
                    if (routedIntent != null && !routedIntent.isBlank()) {
                        intentDistribution.merge(routedIntent, 1L, Long::sum);
                    }
                }
                if (executionPlan != null) {
                    planRuns++;
                }
                String cleanStopReason = stopReason == null || stopReason.isBlank()
                        ? null
                        : SanitizedStudioBridge.scrubLine(stopReason, 48);
                if (cleanStopReason != null) {
                    stopReasonDistribution.merge(cleanStopReason, 1L, Long::sum);
                }

                if (steps != null) {
                    boolean runUsedFanout = false;
                    long runFanoutWallClockMs = 0L;
                    for (AgentTraceStep step : steps) {
                        if (step == null || step.toolName() == null || step.toolName().isBlank()) {
                            continue;
                        }
                        if ("PARALLEL_FANOUT".equalsIgnoreCase(step.executionMode())) {
                            runUsedFanout = true;
                            if (step.wallClockMs() != null && step.wallClockMs() > runFanoutWallClockMs) {
                                runFanoutWallClockMs = step.wallClockMs();
                            }
                        }
                        if ("agent".equalsIgnoreCase(step.kind())) {
                            String subAgent = mapDelegatedSubAgent(step.toolName());
                            if (subAgent != null) {
                                delegated.add(subAgent);
                                subAgentInvocations.merge(subAgent, 1L, Long::sum);
                            }
                        } else if ("tool".equalsIgnoreCase(step.kind())) {
                            toolCount++;
                            if (step.toolName().startsWith("workspace_")) {
                                workspaceFileOperations++;
                            }
                            ToolAccumulator acc = toolAccumulators.computeIfAbsent(
                                    step.toolName().trim(), ToolAccumulator::new);
                            acc.record(step.status(), step.durationMs());
                        }
                    }
                    if (runUsedFanout) {
                        parallelFanoutRuns++;
                        fanoutWallClockSumMs += Math.max(0L, runFanoutWallClockMs);
                    }
                }

                int createdSize = proposalsCreated == null ? 0 : proposalsCreated.size();
                if (createdSize > 0) {
                    pendingCount += createdSize;
                    totalProposals += createdSize;
                }

                String firstAction = createdSize > 0 ? proposalsCreated.getFirst().actionType() : null;
                String firstOutcome = createdSize > 0 ? proposalsCreated.getFirst().status() : null;
                String cleanRunId = runId == null || runId.isBlank() ? null : SanitizedStudioBridge.scrubLine(runId, 64);
                String cleanStop = stopReason == null || stopReason.isBlank() ? null : SanitizedStudioBridge.scrubLine(stopReason, 48);
                String cleanTransition = scaffoldTransition == null || scaffoldTransition.isBlank()
                        ? null : SanitizedStudioBridge.scrubLine(scaffoldTransition, 48);
                traceItem = new RecentTraceItem(
                        cleanTraceId,
                        anonTag,
                        cleanActivity,
                        cleanEngine,
                        socraticMode,
                        List.copyOf(delegated),
                        toolCount,
                        cleanDuration,
                        cleanTokens,
                        cleanStatus,
                        firstAction,
                        firstOutcome,
                        Instant.ofEpochMilli(clock.millis()).toString(),
                        routedIntent,
                        routeSource,
                        prunedCount,
                        planStatus,
                        cleanRunId,
                        cleanStop,
                        cleanTransition
                );
                addRecentTraceLocked(traceItem);
                snapshotToPersist = toPersistedSnapshotLocked();
            }

            persistSnapshotQuietly(snapshotToPersist);
            studioBridge.publishAsync(traceItem);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordTutorRun error: {}", ex.getMessage());
        }
    }

    public void recordPreValidationReject() {
        synchronized (lock) {
            preValidationRejects++;
        }
    }

    /** 记录一次流式问答首字延迟 TTFT（毫秒）。 */
    public void recordTtftMs(long ttftMs) {
        if (ttftMs < 0L) {
            return;
        }
        synchronized (lock) {
            appendBoundedSample(ttftSamples, ttftMs, TTFT_WINDOW_SIZE);
        }
    }

    public long ttftP50Ms() {
        synchronized (lock) {
            return computePercentile(ttftSamples, 0.50);
        }
    }

    public long ttftP95Ms() {
        synchronized (lock) {
            return computeP95(ttftSamples);
        }
    }

    private static long computePercentile(Deque<Long> samples, double quantile) {
        if (samples == null || samples.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = new ArrayList<>(samples);
        sorted.sort(Long::compareTo);
        int idx = (int) Math.ceil(quantile * sorted.size()) - 1;
        idx = Math.max(0, Math.min(sorted.size() - 1, idx));
        return sorted.get(idx);
    }

    public void recordToolErrorCategory(ToolErrorCategory category) {
        if (category == null) {
            return;
        }
        synchronized (lock) {
            switch (category) {
                case TRANSIENT -> transientErrors++;
                case VALIDATION -> validationErrors++;
                case PERMISSION_OR_FATAL -> fatalErrors++;
            }
        }
    }

    public void recordToolRetryAttempt() {
        synchronized (lock) {
            toolRetryAttempts++;
        }
    }

    public void recordToolRetrySuccess() {
        synchronized (lock) {
            toolRetrySuccesses++;
        }
    }

    public void recordLoopDetection() {
        synchronized (lock) {
            loopDetections++;
        }
    }

    public void recordCircuitBreak() {
        synchronized (lock) {
            circuitBreaks++;
        }
    }

    public void recordOffloadWrite(int storedChars) {
        synchronized (lock) {
            offloadCount++;
            if (storedChars > 0) {
                totalOffloadedChars += storedChars;
            }
        }
    }

    public void recordOffloadRead() {
        synchronized (lock) {
            offloadReadCount++;
        }
    }

    public void recordCompactionTriggered(int droppedMessages, int charsBefore, int charsAfter) {
        synchronized (lock) {
            compactionTriggeredCount++;
            compactionDroppedMessagesTotal += Math.max(0, droppedMessages);
            compactionCharsBeforeTotal += Math.max(0, charsBefore);
            compactionCharsAfterTotal += Math.max(0, charsAfter);
        }
    }

    public void recordCompactionAsyncRun() {
        synchronized (lock) {
            compactionAsyncRuns++;
        }
    }

    public void recordCompactionAsyncSuccess() {
        synchronized (lock) {
            compactionAsyncSuccesses++;
        }
    }

    public void recordCompactionAsyncFallback() {
        synchronized (lock) {
            compactionAsyncFallbacks++;
        }
    }

    public void recordCheckpointSave() {
        synchronized (lock) {
            checkpointSaves++;
        }
    }

    public void recordSteer(SteerAction action) {
        if (action == null) {
            return;
        }
        synchronized (lock) {
            switch (action) {
                case APPEND -> steerAppendCount++;
                case REDIRECT -> steerRedirectCount++;
                case ABORT -> steerAbortCount++;
            }
        }
    }

    public void recordResumeAttempt() {
        synchronized (lock) {
            resumeAttempts++;
        }
    }

    public void recordResumeSuccess() {
        synchronized (lock) {
            resumeSuccesses++;
        }
    }

    /**
     * 记录自适应元认知支架阶段流转、双通道适配模式与防自动化偏见拦截计数（异常全隔离，绝不保存学生原文）。
     */
    public void recordScaffoldDecision(
            MetacognitiveStage stage,
            boolean automationBiasGuarded,
            boolean completedPmaLoop
    ) {
        if (stage == null || stage == MetacognitiveStage.NONE) {
            return;
        }
        recordScaffoldDecision(new ScaffoldDecision(
                stage,
                stage.label(),
                automationBiasGuarded,
                completedPmaLoop,
                0,
                completedPmaLoop ? 1 : 0,
                "",
                "",
                MetacognitiveStage.NONE,
                "NONE",
                ""
        ));
    }

    public void recordScaffoldDecision(ScaffoldDecision decision) {
        if (decision == null || decision.stage() == null || decision.stage() == MetacognitiveStage.NONE) {
            return;
        }
        MetacognitiveStage stage = decision.stage();
        MetacognitiveStage prev = decision.previousStage() == null ? MetacognitiveStage.NONE : decision.previousStage();
        String adaptationMode = decision.adaptationMode() == null ? "NONE" : decision.adaptationMode().trim().toUpperCase();
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                switch (stage) {
                    case PLANNING -> scaffoldPlanningTurns++;
                    case MONITORING -> scaffoldMonitoringTurns++;
                    case ADJUSTING -> scaffoldAdjustingTurns++;
                    case FADED -> scaffoldFadedTurns++;
                    default -> {
                    }
                }
                if (decision.automationBiasGuarded() && stage == MetacognitiveStage.PLANNING) {
                    automationBiasInterceptions++;
                }
                if (decision.fadedThisTurn()) {
                    completedPmaLoops++;
                }
                if (prev != MetacognitiveStage.NONE || stage != MetacognitiveStage.NONE) {
                    String edgeKey = prev.name() + "->" + stage.name();
                    scaffoldStageTransitions.merge(edgeKey, 1L, Long::sum);
                }
                switch (adaptationMode) {
                    case "LOAD_REDUCED_CHUNKED" -> scaffoldLoadReducedTurns++;
                    case "MISCONCEPTION_TARGETED" -> scaffoldMisconceptionTargetedTurns++;
                    case "EXPERTISE_FAST_FADE" -> scaffoldExpertiseFastFadeTurns++;
                    default -> {
                    }
                }
                if (decision.pedagogicalMove() != null) {
                    scaffoldPedagogicalMoves.merge(decision.pedagogicalMove().name(), 1L, Long::sum);
                }
                if (decision.selfBridgedThisTurn()) {
                    scaffoldSelfBridgedLoops++;
                }
                if (decision.budgetBailoutThisTurn()) {
                    scaffoldBudgetBailoutLoops++;
                }
                if (decision.userDirectSkipThisTurn()) {
                    scaffoldUserDirectSkipLoops++;
                }
                if (decision.fadedThisTurn() && decision.turnsInConvergedLoop() > 0) {
                    scaffoldConvergedLoopTurnsSum += decision.turnsInConvergedLoop();
                    scaffoldConvergedLoopCount++;
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordScaffoldDecision error: {}", ex.getMessage());
        }
    }

    /**
     * 记录 KG-FVA 声明级忠实度审计脱敏指标（仅汇总数值与分类计数，绝不保存答案或声明正文）。
     */
    public void recordFaithfulnessAudit(FaithfulnessModels.FaithfulnessAuditReport report) {
        if (report == null) {
            return;
        }
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                faithfulnessAuditedRuns++;
                switch (report.riskLevel()) {
                    case FaithfulnessModels.RISK_VERIFIED -> faithfulnessVerifiedRuns++;
                    case FaithfulnessModels.RISK_CONTRADICTION_ALERT -> faithfulnessContradictionAlertRuns++;
                    default -> faithfulnessCautionRuns++;
                }
                faithfulnessEntailmentSum += finiteOrZero(report.symbolicEntailment());
                faithfulnessContradictionSum += finiteOrZero(report.contradictionRate());
                faithfulnessNetFidelitySum += finiteOrZero(report.netFidelity());
                faithfulnessCoverageSum += finiteOrZero(report.tripleCoverage());
                for (FaithfulnessModels.ClaimVerdict v : report.claimVerdicts()) {
                    if (v == null || v.issueFlags() == null) {
                        continue;
                    }
                    for (String flag : v.issueFlags()) {
                        switch (flag) {
                            case FaithfulnessModels.FLAG_DIRECTION_INVERSION -> faithfulnessDirectionInversionCount++;
                            case FaithfulnessModels.FLAG_NEGATION_CONFLICT -> faithfulnessNegationConflictCount++;
                            case FaithfulnessModels.FLAG_QUALIFIER_OMITTED -> faithfulnessQualifierOmittedCount++;
                            case FaithfulnessModels.FLAG_UNSUPPORTED_NUMBER -> faithfulnessUnsupportedNumberCount++;
                            default -> {
                            }
                        }
                    }
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordFaithfulnessAudit error: {}", ex.getMessage());
        }
    }

    /**
     * 记录 CRAG 检索充分度门控分档计数（仅脱敏计数，异常全隔离）。
     */
    public void recordCragAction(String action) {
        if (action == null || action.isBlank()) {
            return;
        }
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                switch (action.trim().toUpperCase()) {
                    case CragRetrievalGateSupport.ACTION_CORRECT -> cragCorrectCount++;
                    case CragRetrievalGateSupport.ACTION_AMBIGUOUS -> cragAmbiguousCount++;
                    case CragRetrievalGateSupport.ACTION_INCORRECT_REWRITTEN -> cragIncorrectRewrittenCount++;
                    case CragRetrievalGateSupport.ACTION_INCORRECT_FALLBACK -> cragIncorrectFallbackCount++;
                    default -> {
                        return;
                    }
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordCragAction error: {}", ex.getMessage());
        }
    }

    /**
     * 记录流式 faithfulness_patch 自愈建议触发与发出计数（异常全隔离）。
     */
    public void recordFaithfulnessPatch(boolean emitted) {
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                patchTriggeredCount++;
                if (emitted) {
                    patchEmittedCount++;
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordFaithfulnessPatch error: {}", ex.getMessage());
        }
    }

    /**
     * 记录一次多轮费曼自检评测（仅脱敏计数与收敛状态，绝不保存讲解文本）。
     */
    public void recordFeynmanRound(
            String traceId,
            String userId,
            String sessionId,
            int round,
            long durationMs,
            boolean converged,
            boolean degraded,
            boolean failed
    ) {
        try {
            ensureSnapshotLoaded();
            long cleanDuration = Math.max(0L, durationMs);
            String cleanStatus = failed ? "ERROR" : (degraded ? "DEGRADED" : "SUCCESS");
            String anonTag = anonymizeSessionTag(userId, sessionId);
            String cleanTraceId = SanitizedStudioBridge.scrubLine(traceId, 64);

            PersistedSnapshot snapshotToPersist;
            RecentTraceItem traceItem;

            synchronized (lock) {
                totalRuns++;
                feynmanRuns++;
                if (converged) {
                    feynmanConvergedCount++;
                }
                if ("SUCCESS".equals(cleanStatus)) {
                    successRuns++;
                } else if ("DEGRADED".equals(cleanStatus)) {
                    degradedRuns++;
                } else {
                    failedRuns++;
                }
                durationSumMs += cleanDuration;
                appendBoundedSample(durationSamples, cleanDuration, DURATION_WINDOW_SIZE);
                subAgentInvocations.merge("FeynmanDialogueAgent", 1L, Long::sum);

                traceItem = new RecentTraceItem(
                        cleanTraceId,
                        anonTag,
                        "FEYNMAN_R" + Math.max(1, round),
                        TutorAgentOrchestrator.ENGINE_NAME,
                        false,
                        List.of("FeynmanDialogueAgent"),
                        1,
                        cleanDuration,
                        0L,
                        cleanStatus,
                        null,
                        converged ? "CONVERGED" : "CONTINUE",
                        Instant.ofEpochMilli(clock.millis()).toString()
                );
                addRecentTraceLocked(traceItem);
                snapshotToPersist = toPersistedSnapshotLocked();
            }

            persistSnapshotQuietly(snapshotToPersist);
            studioBridge.publishAsync(traceItem);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordFeynmanRound error: {}", ex.getMessage());
        }
    }

    /**
     * 记录管理端 PPT 智能建课流水线脱敏执行摘要（绝不含课件原文、系统提示词或答案字段）。
     */
    public void recordPptPipelineRun(
            String traceId,
            String adminUserId,
            String jobId,
            String stage,
            long durationMs,
            String status,
            List<String> agentNames
    ) {
        try {
            ensureSnapshotLoaded();
            long cleanDuration = Math.max(0L, durationMs);
            String cleanStatus = normalizeStatus(status);
            String anonTag = anonymizeSessionTag(adminUserId, jobId);
            String cleanTraceId = SanitizedStudioBridge.scrubLine(traceId, 64);
            List<String> cleanAgents = agentNames == null ? List.of() : agentNames.stream()
                    .filter(n -> n != null && !n.isBlank())
                    .map(n -> SanitizedStudioBridge.scrubLine(n, 48))
                    .distinct()
                    .toList();

            PersistedSnapshot snapshotToPersist;
            RecentTraceItem traceItem;

            synchronized (lock) {
                totalRuns++;
                if ("SUCCESS".equals(cleanStatus)) {
                    successRuns++;
                } else if ("DEGRADED".equals(cleanStatus)) {
                    degradedRuns++;
                } else {
                    failedRuns++;
                }
                durationSumMs += cleanDuration;
                appendBoundedSample(durationSamples, cleanDuration, DURATION_WINDOW_SIZE);
                for (String agent : cleanAgents) {
                    subAgentInvocations.merge(agent, 1L, Long::sum);
                }

                traceItem = new RecentTraceItem(
                        cleanTraceId,
                        anonTag,
                        "PPT_" + SanitizedStudioBridge.scrubLine(stage == null ? "PIPELINE" : stage, 24),
                        TutorAgentOrchestrator.ENGINE_NAME,
                        false,
                        cleanAgents,
                        cleanAgents.size(),
                        cleanDuration,
                        0L,
                        cleanStatus,
                        "PPT_COURSE_PIPELINE",
                        SanitizedStudioBridge.scrubLine(stage, 32),
                        Instant.ofEpochMilli(clock.millis()).toString()
                );
                addRecentTraceLocked(traceItem);
                snapshotToPersist = toPersistedSnapshotLocked();
            }

            persistSnapshotQuietly(snapshotToPersist);
            studioBridge.publishAsync(traceItem);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordPptPipelineRun error: {}", ex.getMessage());
        }
    }

    /**
     * 记录 HITL 审批状态流转（维持提案桶总数守恒，仅含动作类型与状态，不含正文参数）。
     */
    public void recordHitlDecision(
            String traceId,
            String userId,
            String sessionId,
            String actionType,
            String previousStatus,
            String finalStatus,
            long durationMs
    ) {
        try {
            ensureSnapshotLoaded();
            String cleanPrev = previousStatus == null ? "" : previousStatus.trim().toUpperCase();
            String cleanFinal = finalStatus == null ? "FAILED" : finalStatus.trim().toUpperCase();
            String cleanAction = SanitizedStudioBridge.scrubLine(actionType, 40);
            String anonTag = anonymizeSessionTag(userId, sessionId);
            String cleanTraceId = SanitizedStudioBridge.scrubLine(traceId, 64);
            long cleanDuration = Math.max(0L, durationMs);

            PersistedSnapshot snapshotToPersist;
            RecentTraceItem traceItem;

            synchronized (lock) {
                decrementBucketLocked(cleanPrev);
                incrementBucketLocked(cleanFinal);
                long bucketSum = pendingCount + approvedCount + rejectedCount + expiredCount + failedCount;
                if (totalProposals < bucketSum) {
                    totalProposals = bucketSum;
                }

                String traceStatus = switch (cleanFinal) {
                    case "FAILED" -> "ERROR";
                    case "EXPIRED" -> "DEGRADED";
                    default -> "SUCCESS";
                };
                traceItem = new RecentTraceItem(
                        cleanTraceId,
                        anonTag,
                        "HITL_DECISION",
                        TutorAgentOrchestrator.ENGINE_NAME,
                        false,
                        List.of(),
                        0,
                        cleanDuration,
                        0L,
                        traceStatus,
                        cleanAction,
                        cleanFinal,
                        Instant.ofEpochMilli(clock.millis()).toString()
                );
                addRecentTraceLocked(traceItem);
                snapshotToPersist = toPersistedSnapshotLocked();
            }

            persistSnapshotQuietly(snapshotToPersist);
            studioBridge.publishAsync(traceItem);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordHitlDecision error: {}", ex.getMessage());
        }
    }

    /**
     * 记录一次 JOL 学习判断与 10 秒脱辅微测元认知校准结果（去标识化聚合，异常全隔离）。
     */
    public void recordJolCalibration(
            CalibrationQuadrant quadrant,
            boolean correct,
            double absoluteError,
            double brierScore
    ) {
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                calibrationTotalChecks++;
                if (correct) {
                    calibrationCorrectCount++;
                }
                if (quadrant == CalibrationQuadrant.ILLUSION_OF_COMPETENCE) {
                    calibrationIllusionCount++;
                } else if (quadrant == CalibrationQuadrant.UNDERCONFIDENT_MASTERY) {
                    calibrationUnderconfidentCount++;
                }
                if (Double.isFinite(absoluteError) && absoluteError >= 0.0) {
                    calibrationAbsErrorSum += absoluteError;
                }
                if (Double.isFinite(brierScore) && brierScore >= 0.0) {
                    calibrationBrierSum += brierScore;
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordJolCalibration error: {}", ex.getMessage());
        }
    }

    public OverviewResponse getOverview(int limit) {
        ensureSnapshotLoaded();
        int effectiveLimit = Math.max(1, Math.min(100, limit));
        SanitizedStudioBridge.StudioHealthSnapshot studioHealth = studioBridge.healthSnapshot();
        RuntimeHealth runtime = new RuntimeHealth(
                properties.isEnabled(),
                useRedis() ? "redis" : "memory",
                studioHealth.enabled(),
                studioHealth.status(),
                studioHealth.urlConfigured(),
                studioHealth.project(),
                studioHealth.droppedReports(),
                studioHealth.lastReportAt(),
                studioHealth.lastErrorSummary()
        );

        synchronized (lock) {
            long avgDuration = totalRuns == 0 ? 0L : Math.round((double) durationSumMs / totalRuns);
            long p95Duration = computeP95(durationSamples);
            long ttftP50 = computePercentile(ttftSamples, 0.50);
            long ttftP95 = computeP95(ttftSamples);
            double socraticRatio = totalRuns == 0 ? 0.0 : roundOneDecimal((socraticRuns * 100.0) / totalRuns);
            long avgFanoutWallClock = parallelFanoutRuns == 0
                    ? 0L
                    : Math.round((double) fanoutWallClockSumMs / parallelFanoutRuns);
            SummaryMetrics summary = new SummaryMetrics(
                    totalRuns,
                    successRuns,
                    failedRuns,
                    degradedRuns,
                    avgDuration,
                    p95Duration,
                    totalEstimatedTokens,
                    socraticRuns,
                    socraticRatio,
                    feynmanRuns,
                    feynmanConvergedCount,
                    parallelFanoutRuns,
                    avgFanoutWallClock,
                    workspaceFileOperations,
                    routedRuns,
                    prunedToolCallsTotal,
                    planRuns,
                    ttftP50,
                    ttftP95
            );

            List<IntentStat> intents = intentDistribution.entrySet().stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .map(e -> new IntentStat(
                            e.getKey(),
                            INTENT_LABELS.getOrDefault(e.getKey(), e.getKey()),
                            e.getValue()))
                    .toList();

            List<SubAgentStat> subAgents = subAgentInvocations.entrySet().stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .map(e -> new SubAgentStat(
                            e.getKey(),
                            SUBAGENT_LABELS.getOrDefault(e.getKey(), e.getKey()),
                            e.getValue()))
                    .toList();

            List<ToolStat> tools = toolAccumulators.values().stream()
                    .sorted(Comparator.comparingLong((ToolAccumulator a) -> a.calls).reversed())
                    .map(ToolAccumulator::toStat)
                    .toList();

            long decided = approvedCount + rejectedCount;
            double approvalRate = decided == 0 ? 0.0 : roundOneDecimal((approvedCount * 100.0) / decided);
            HitlMetrics hitl = new HitlMetrics(
                    totalProposals,
                    pendingCount,
                    approvedCount,
                    rejectedCount,
                    expiredCount,
                    failedCount,
                    approvalRate
            );

            List<RecentTraceItem> traces = recentTraces.stream()
                    .limit(effectiveLimit)
                    .toList();

            AgentBulkheadDispatcher dispatcher = this.bulkheadDispatcher;
            List<BulkheadDomainStat> bulkheadStats = dispatcher == null ? List.of() : dispatcher.snapshotStats();
            RuntimeResilienceMetrics runtimeResilience = new RuntimeResilienceMetrics(
                    bulkheadStats,
                    Map.copyOf(stopReasonDistribution),
                    new ToolGovernanceMetrics(
                            preValidationRejects,
                            transientErrors,
                            validationErrors,
                            fatalErrors,
                            toolRetryAttempts,
                            toolRetrySuccesses,
                            loopDetections,
                            circuitBreaks
                    ),
                    new ContextOffloadMetrics(offloadCount, offloadReadCount, totalOffloadedChars),
                    new CheckpointSteerMetrics(
                            checkpointSaves,
                            steerAppendCount,
                            steerRedirectCount,
                            steerAbortCount,
                            resumeAttempts,
                            resumeSuccesses
                    ),
                    new ContextCompactionMetrics(
                            compactionTriggeredCount,
                            compactionDroppedMessagesTotal,
                            compactionCharsBeforeTotal,
                            compactionCharsAfterTotal,
                            compactionAsyncRuns,
                            compactionAsyncSuccesses,
                            compactionAsyncFallbacks
                    )
            );

            long aToM = scaffoldStageTransitions.getOrDefault("ADJUSTING->MONITORING", 0L);
            long aToF = scaffoldStageTransitions.getOrDefault("ADJUSTING->FADED", 0L);
            double stallRecoveryRate = scaffoldAdjustingTurns == 0
                    ? 0.0
                    : roundFourDecimals(Math.min(1.0, (double) (aToM + aToF) / scaffoldAdjustingTurns));
            double selfBridgedRate = completedPmaLoops == 0
                    ? 0.0
                    : roundFourDecimals(Math.min(1.0, (double) scaffoldSelfBridgedLoops / completedPmaLoops));
            double avgTurnsToConvergence = scaffoldConvergedLoopCount == 0
                    ? 0.0
                    : roundFourDecimals((double) scaffoldConvergedLoopTurnsSum / scaffoldConvergedLoopCount);

            ScaffoldingMetrics scaffolding = new ScaffoldingMetrics(
                    scaffoldPlanningTurns,
                    scaffoldMonitoringTurns,
                    scaffoldAdjustingTurns,
                    scaffoldFadedTurns,
                    automationBiasInterceptions,
                    completedPmaLoops,
                    Map.copyOf(scaffoldStageTransitions),
                    scaffoldLoadReducedTurns,
                    scaffoldMisconceptionTargetedTurns,
                    scaffoldExpertiseFastFadeTurns,
                    stallRecoveryRate,
                    Map.copyOf(scaffoldPedagogicalMoves),
                    scaffoldSelfBridgedLoops,
                    scaffoldBudgetBailoutLoops,
                    scaffoldUserDirectSkipLoops,
                    selfBridgedRate,
                    avgTurnsToConvergence
            );

            boolean hasFaithfulnessOrCrag = faithfulnessAuditedRuns > 0
                    || cragCorrectCount > 0 || cragAmbiguousCount > 0
                    || cragIncorrectRewrittenCount > 0 || cragIncorrectFallbackCount > 0
                    || patchTriggeredCount > 0 || patchEmittedCount > 0;
            FaithfulnessMetrics faithfulness = !hasFaithfulnessOrCrag
                    ? FaithfulnessMetrics.empty()
                    : new FaithfulnessMetrics(
                            faithfulnessAuditedRuns,
                            faithfulnessVerifiedRuns,
                            faithfulnessCautionRuns,
                            faithfulnessContradictionAlertRuns,
                            faithfulnessAuditedRuns == 0 ? 0.0 : roundFourDecimals(faithfulnessEntailmentSum / faithfulnessAuditedRuns),
                            faithfulnessAuditedRuns == 0 ? 0.0 : roundFourDecimals(faithfulnessContradictionSum / faithfulnessAuditedRuns),
                            faithfulnessAuditedRuns == 0 ? 0.0 : roundFourDecimals(faithfulnessNetFidelitySum / faithfulnessAuditedRuns),
                            faithfulnessAuditedRuns == 0 ? 0.0 : roundFourDecimals(faithfulnessCoverageSum / faithfulnessAuditedRuns),
                            faithfulnessDirectionInversionCount,
                            faithfulnessNegationConflictCount,
                            faithfulnessQualifierOmittedCount,
                            faithfulnessUnsupportedNumberCount,
                            cragCorrectCount,
                            cragAmbiguousCount,
                            cragIncorrectRewrittenCount,
                            cragIncorrectFallbackCount,
                            patchTriggeredCount,
                            patchEmittedCount
                    );

            CalibrationMetrics calibration = calibrationTotalChecks == 0
                    ? CalibrationMetrics.empty()
                    : new CalibrationMetrics(
                            calibrationTotalChecks,
                            calibrationCorrectCount,
                            calibrationIllusionCount,
                            calibrationUnderconfidentCount,
                            roundFourDecimals(calibrationAbsErrorSum / calibrationTotalChecks),
                            roundFourDecimals(calibrationBrierSum / calibrationTotalChecks),
                            roundFourDecimals(Math.min(1.0, (double) calibrationIllusionCount / calibrationTotalChecks))
                    );

            List<PedagogyLabStat> labStats = pedagogyLabAccumulators.values().stream()
                    .sorted(Comparator.comparingLong((LabAccumulator a) -> a.totalRuns).reversed()
                            .thenComparing(a -> a.labKey))
                    .map(LabAccumulator::toStat)
                    .toList();

            long totalCacheLookups = semanticCacheHits + semanticCacheMisses;
            AgentObservabilityModels.SemanticCacheMetrics semanticCache = totalCacheLookups == 0
                    ? AgentObservabilityModels.SemanticCacheMetrics.empty()
                    : new AgentObservabilityModels.SemanticCacheMetrics(
                            semanticCacheHits,
                            semanticCacheMisses,
                            roundOneDecimal((semanticCacheHits * 100.0) / totalCacheLookups)
                    );

            Map<String, Double> dimAvgs = new LinkedHashMap<>();
            for (var entry : pedagogyDimCount.entrySet()) {
                long cnt = entry.getValue() == null ? 0L : entry.getValue();
                if (cnt > 0L) {
                    long earned = pedagogyDimEarnedSum.getOrDefault(entry.getKey(), 0L);
                    dimAvgs.put(entry.getKey(), roundFourDecimals((double) earned / cnt));
                }
            }
            AgentObservabilityModels.PedagogicalRubricMetrics pedagogicalRubric = pedagogyAuditedRuns == 0
                    ? AgentObservabilityModels.PedagogicalRubricMetrics.empty()
                    : new AgentObservabilityModels.PedagogicalRubricMetrics(
                            pedagogyAuditedRuns,
                            pedagogyPassedRuns,
                            roundOneDecimal((double) pedagogyScoreSum / pedagogyAuditedRuns),
                            roundOneDecimal((pedagogyPassedRuns * 100.0) / pedagogyAuditedRuns),
                            dimAvgs
                    );

            return new OverviewResponse(
                    runtime,
                    summary,
                    subAgents,
                    tools,
                    hitl,
                    traces,
                    COMPLIANCE_NOTICE,
                    Instant.ofEpochMilli(clock.millis()).toString(),
                    intents,
                    runtimeResilience,
                    scaffolding,
                    faithfulness,
                    calibration,
                    labStats,
                    semanticCache,
                    pedagogicalRubric
            );
        }
    }

    static String anonymizeSessionTag(String userId, String sessionId) {
        String rawUser = userId == null ? "" : userId.trim();
        String rawSession = sessionId == null ? "" : sessionId.trim();
        if (rawUser.isEmpty() && rawSession.isEmpty()) {
            return "STU-ANON";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((rawUser + "|" + rawSession).getBytes(StandardCharsets.UTF_8));
            String hex = HexFormat.of().formatHex(digest);
            return "STU-" + hex.substring(0, 6).toUpperCase();
        } catch (NoSuchAlgorithmException impossible) {
            return "STU-ANON";
        }
    }

    private static String mapDelegatedSubAgent(String toolName) {
        if ("call_learner_context_analyst".equals(toolName)) {
            return "LearnerContextAnalyst";
        }
        if ("call_graph_evidence_coach".equals(toolName)) {
            return "GraphEvidenceCoach";
        }
        return null;
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "SUCCESS";
        }
        return switch (status.trim().toUpperCase()) {
            case "DEGRADED" -> "DEGRADED";
            case "ERROR", "FAILED" -> "ERROR";
            default -> "SUCCESS";
        };
    }

    private void decrementBucketLocked(String status) {
        switch (status) {
            case "PENDING" -> pendingCount = Math.max(0L, pendingCount - 1);
            case "FAILED" -> failedCount = Math.max(0L, failedCount - 1);
            case "APPROVED" -> approvedCount = Math.max(0L, approvedCount - 1);
            case "REJECTED" -> rejectedCount = Math.max(0L, rejectedCount - 1);
            case "EXPIRED" -> expiredCount = Math.max(0L, expiredCount - 1);
            default -> {
                // 未事前登记的提案直接计新桶
            }
        }
    }

    private void incrementBucketLocked(String status) {
        switch (status) {
            case "PENDING" -> pendingCount++;
            case "APPROVED" -> approvedCount++;
            case "REJECTED" -> rejectedCount++;
            case "EXPIRED" -> expiredCount++;
            default -> failedCount++;
        }
    }

    private void addRecentTraceLocked(RecentTraceItem item) {
        recentTraces.addFirst(item);
        int cap = properties.getObservability().getMaxRecentTraces();
        while (recentTraces.size() > cap) {
            recentTraces.removeLast();
        }
    }

    private boolean useRedis() {
        return redisTemplate != null
                && properties.getSession() != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String redisOverviewKey() {
        String prefix = properties.getSession() != null ? properties.getSession().getKeyPrefix() : "slp:as:";
        return prefix + "obs:overview";
    }

    /**
     * 记录一次语义缓存（MeanCache）查询命中或未命中计数（异常全隔离）。
     */
    public void recordSemanticCache(boolean hit) {
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                if (hit) {
                    semanticCacheHits++;
                } else {
                    semanticCacheMisses++;
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordSemanticCache error: {}", ex.getMessage());
        }
    }

    /**
     * 记录一次 MRBench 八维教学法在线审计脱敏评分（绝不保存回答原文）。
     */
    public void recordPedagogicalRubric(
            edu.wfust.learning.common.pedagogy.PedagogicalRubricAuditor.RubricAuditResult result
    ) {
        if (result == null) {
            return;
        }
        try {
            ensureSnapshotLoaded();
            PersistedSnapshot snapshotToPersist;
            synchronized (lock) {
                pedagogyAuditedRuns++;
                if (result.passed()) {
                    pedagogyPassedRuns++;
                }
                pedagogyScoreSum += Math.max(0, Math.min(100, result.overallScore()));
                if (result.dimensions() != null) {
                    for (var dim : result.dimensions()) {
                        if (dim == null || dim.code() == null || dim.code().isBlank()) continue;
                        pedagogyDimEarnedSum.merge(dim.code(), (long) Math.max(0, dim.score()), Long::sum);
                        pedagogyDimCount.merge(dim.code(), 1L, Long::sum);
                    }
                }
                snapshotToPersist = toPersistedSnapshotLocked();
            }
            persistSnapshotQuietly(snapshotToPersist);
        } catch (Throwable ex) {
            log.debug("Ignored observability recordPedagogicalRubric error: {}", ex.getMessage());
        }
    }

    public void recordPedagogyLabRun(
            String labKey,
            String labLabel,
            int score,
            boolean passed,
            boolean degraded,
            long durationMs
    ) {
        if (labKey == null || labKey.isBlank()) {
            return;
        }
        String cleanKey = SanitizedStudioBridge.scrubLine(labKey, 48).toUpperCase();
        String cleanLabel = (labLabel == null || labLabel.isBlank()) ? cleanKey : SanitizedStudioBridge.scrubLine(labLabel, 48);
        ensureSnapshotLoaded();
        PersistedSnapshot snapshotToPersist;
        synchronized (lock) {
            LabAccumulator acc = pedagogyLabAccumulators.computeIfAbsent(cleanKey, k -> new LabAccumulator(k, cleanLabel));
            acc.record(score, passed, degraded, durationMs);
            totalPedagogyLabCalls.incrementAndGet();
            snapshotToPersist = toPersistedSnapshotLocked();
        }
        persistSnapshotQuietly(snapshotToPersist);
    }

    private static final class LabAccumulator {
        private final String labKey;
        private String labLabel;
        private long totalRuns;
        private long passedRuns;
        private long degradedRuns;
        private long scoreSum;
        private long durationSumMs;

        LabAccumulator(String labKey, String labLabel) {
            this.labKey = labKey;
            this.labLabel = labLabel;
        }

        void record(int score, boolean passed, boolean degraded, long durationMs) {
            totalRuns++;
            if (passed) passedRuns++;
            if (degraded) degradedRuns++;
            scoreSum += Math.max(0, Math.min(100, score));
            durationSumMs += Math.max(0L, durationMs);
        }

        void restore(PersistedLab saved) {
            if (saved.labLabel() != null && !saved.labLabel().isBlank()) {
                this.labLabel = saved.labLabel();
            }
            this.totalRuns = Math.max(0L, saved.totalRuns());
            this.passedRuns = Math.max(0L, saved.passedRuns());
            this.degradedRuns = Math.max(0L, saved.degradedRuns());
            this.scoreSum = Math.max(0L, saved.scoreSum());
            this.durationSumMs = Math.max(0L, saved.durationSumMs());
        }

        PedagogyLabStat toStat() {
            double passRate = totalRuns == 0 ? 0.0 : roundOneDecimal((passedRuns * 100.0) / totalRuns);
            double avgScore = totalRuns == 0 ? 0.0 : roundOneDecimal((double) scoreSum / totalRuns);
            long avgDur = totalRuns == 0 ? 0L : Math.round((double) durationSumMs / totalRuns);
            return new PedagogyLabStat(labKey, labLabel, totalRuns, passedRuns, degradedRuns, passRate, avgScore, avgDur);
        }

        PersistedLab toPersisted() {
            return new PersistedLab(labKey, labLabel, totalRuns, passedRuns, degradedRuns, scoreSum, durationSumMs);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PersistedLab(
            String labKey,
            String labLabel,
            long totalRuns,
            long passedRuns,
            long degradedRuns,
            long scoreSum,
            long durationSumMs
    ) { }

    private void ensureSnapshotLoaded() {
        if (!useRedis() || snapshotLoaded.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextLoadRetryEpochMs || !snapshotLoaded.compareAndSet(false, true)) {
            return;
        }
        try {
            String raw = redisTemplate.opsForValue().get(redisOverviewKey());
            if (raw == null || raw.isBlank()) {
                return;
            }
            PersistedSnapshot loaded = snapshotCodec.decode(raw, PersistedSnapshot.class);
            if (loaded == null) {
                return;
            }
            synchronized (lock) {
                if (this.totalRuns > 0 || this.totalProposals > 0
                        || this.faithfulnessAuditedRuns > 0 || this.calibrationTotalChecks > 0
                        || this.totalPedagogyLabCalls.get() > 0
                        || this.semanticCacheHits > 0 || this.semanticCacheMisses > 0
                        || this.pedagogyAuditedRuns > 0) {
                    return;
                }
                this.totalRuns = Math.max(0L, loaded.totalRuns());
                this.successRuns = Math.max(0L, loaded.successRuns());
                this.failedRuns = Math.max(0L, loaded.failedRuns());
                this.degradedRuns = Math.max(0L, loaded.degradedRuns());
                this.durationSumMs = Math.max(0L, loaded.durationSumMs());
                this.totalEstimatedTokens = Math.max(0L, loaded.totalEstimatedTokens());
                this.socraticRuns = Math.max(0L, loaded.socraticRuns());
                this.feynmanRuns = Math.max(0L, loaded.feynmanRuns());
                this.feynmanConvergedCount = Math.max(0L, loaded.feynmanConvergedCount());
                this.parallelFanoutRuns = Math.max(0L, loaded.parallelFanoutRuns());
                this.fanoutWallClockSumMs = Math.max(0L, loaded.fanoutWallClockSumMs());
                this.workspaceFileOperations = Math.max(0L, loaded.workspaceFileOperations());
                this.routedRuns = Math.max(0L, loaded.routedRuns());
                this.prunedToolCallsTotal = Math.max(0L, loaded.prunedToolCallsTotal());
                this.planRuns = Math.max(0L, loaded.planRuns());
                if (loaded.intentDistribution() != null) {
                    this.intentDistribution.putAll(loaded.intentDistribution());
                }
                this.preValidationRejects = Math.max(0L, loaded.preValidationRejects());
                this.transientErrors = Math.max(0L, loaded.transientErrors());
                this.validationErrors = Math.max(0L, loaded.validationErrors());
                this.fatalErrors = Math.max(0L, loaded.fatalErrors());
                this.toolRetryAttempts = Math.max(0L, loaded.toolRetryAttempts());
                this.toolRetrySuccesses = Math.max(0L, loaded.toolRetrySuccesses());
                this.loopDetections = Math.max(0L, loaded.loopDetections());
                this.circuitBreaks = Math.max(0L, loaded.circuitBreaks());
                this.offloadCount = Math.max(0L, loaded.offloadCount());
                this.offloadReadCount = Math.max(0L, loaded.offloadReadCount());
                this.totalOffloadedChars = Math.max(0L, loaded.totalOffloadedChars());
                this.checkpointSaves = Math.max(0L, loaded.checkpointSaves());
                this.steerAppendCount = Math.max(0L, loaded.steerAppendCount());
                this.steerRedirectCount = Math.max(0L, loaded.steerRedirectCount());
                this.steerAbortCount = Math.max(0L, loaded.steerAbortCount());
                this.resumeAttempts = Math.max(0L, loaded.resumeAttempts());
                this.resumeSuccesses = Math.max(0L, loaded.resumeSuccesses());
                this.scaffoldPlanningTurns = Math.max(0L, loaded.scaffoldPlanningTurns());
                this.scaffoldMonitoringTurns = Math.max(0L, loaded.scaffoldMonitoringTurns());
                this.scaffoldAdjustingTurns = Math.max(0L, loaded.scaffoldAdjustingTurns());
                this.scaffoldFadedTurns = Math.max(0L, loaded.scaffoldFadedTurns());
                this.automationBiasInterceptions = Math.max(0L, loaded.automationBiasInterceptions());
                this.completedPmaLoops = Math.max(0L, loaded.completedPmaLoops());
                this.scaffoldLoadReducedTurns = Math.max(0L, loaded.scaffoldLoadReducedTurns());
                this.scaffoldMisconceptionTargetedTurns = Math.max(0L, loaded.scaffoldMisconceptionTargetedTurns());
                this.scaffoldExpertiseFastFadeTurns = Math.max(0L, loaded.scaffoldExpertiseFastFadeTurns());
                if (loaded.scaffoldStageTransitions() != null) {
                    this.scaffoldStageTransitions.putAll(loaded.scaffoldStageTransitions());
                }
                if (loaded.scaffoldPedagogicalMoves() != null) {
                    this.scaffoldPedagogicalMoves.putAll(loaded.scaffoldPedagogicalMoves());
                }
                this.scaffoldSelfBridgedLoops = Math.max(0L, loaded.scaffoldSelfBridgedLoops());
                this.scaffoldBudgetBailoutLoops = Math.max(0L, loaded.scaffoldBudgetBailoutLoops());
                this.scaffoldUserDirectSkipLoops = Math.max(0L, loaded.scaffoldUserDirectSkipLoops());
                this.scaffoldConvergedLoopTurnsSum = Math.max(0L, loaded.scaffoldConvergedLoopTurnsSum());
                this.scaffoldConvergedLoopCount = Math.max(0L, loaded.scaffoldConvergedLoopCount());
                this.faithfulnessAuditedRuns = Math.max(0L, loaded.faithfulnessAuditedRuns());
                this.faithfulnessVerifiedRuns = Math.max(0L, loaded.faithfulnessVerifiedRuns());
                this.faithfulnessCautionRuns = Math.max(0L, loaded.faithfulnessCautionRuns());
                this.faithfulnessContradictionAlertRuns = Math.max(0L, loaded.faithfulnessContradictionAlertRuns());
                this.faithfulnessEntailmentSum = finiteOrZero(loaded.faithfulnessEntailmentSum());
                this.faithfulnessContradictionSum = finiteOrZero(loaded.faithfulnessContradictionSum());
                this.faithfulnessNetFidelitySum = finiteOrZero(loaded.faithfulnessNetFidelitySum());
                this.faithfulnessCoverageSum = finiteOrZero(loaded.faithfulnessCoverageSum());
                this.faithfulnessDirectionInversionCount = Math.max(0L, loaded.faithfulnessDirectionInversionCount());
                this.faithfulnessNegationConflictCount = Math.max(0L, loaded.faithfulnessNegationConflictCount());
                this.faithfulnessQualifierOmittedCount = Math.max(0L, loaded.faithfulnessQualifierOmittedCount());
                this.faithfulnessUnsupportedNumberCount = Math.max(0L, loaded.faithfulnessUnsupportedNumberCount());
                this.cragCorrectCount = Math.max(0L, loaded.cragCorrectCount());
                this.cragAmbiguousCount = Math.max(0L, loaded.cragAmbiguousCount());
                this.cragIncorrectRewrittenCount = Math.max(0L, loaded.cragIncorrectRewrittenCount());
                this.cragIncorrectFallbackCount = Math.max(0L, loaded.cragIncorrectFallbackCount());
                this.patchTriggeredCount = Math.max(0L, loaded.patchTriggeredCount());
                this.patchEmittedCount = Math.max(0L, loaded.patchEmittedCount());
                this.calibrationTotalChecks = Math.max(0L, loaded.calibrationTotalChecks());
                this.calibrationCorrectCount = Math.max(0L, loaded.calibrationCorrectCount());
                this.calibrationIllusionCount = Math.max(0L, loaded.calibrationIllusionCount());
                this.calibrationUnderconfidentCount = Math.max(0L, loaded.calibrationUnderconfidentCount());
                this.calibrationAbsErrorSum = Math.max(0.0, finiteOrZero(loaded.calibrationAbsErrorSum()));
                this.calibrationBrierSum = Math.max(0.0, finiteOrZero(loaded.calibrationBrierSum()));
                this.compactionTriggeredCount = Math.max(0L, loaded.compactionTriggeredCount());
                this.compactionDroppedMessagesTotal = Math.max(0L, loaded.compactionDroppedMessagesTotal());
                this.compactionCharsBeforeTotal = Math.max(0L, loaded.compactionCharsBeforeTotal());
                this.compactionCharsAfterTotal = Math.max(0L, loaded.compactionCharsAfterTotal());
                this.compactionAsyncRuns = Math.max(0L, loaded.compactionAsyncRuns());
                this.compactionAsyncSuccesses = Math.max(0L, loaded.compactionAsyncSuccesses());
                this.compactionAsyncFallbacks = Math.max(0L, loaded.compactionAsyncFallbacks());
                if (loaded.stopReasonDistribution() != null) {
                    this.stopReasonDistribution.putAll(loaded.stopReasonDistribution());
                }
                if (loaded.durationSamples() != null) {
                    for (Long sample : loaded.durationSamples()) {
                        if (sample != null && sample >= 0) {
                            appendBoundedSample(durationSamples, sample, DURATION_WINDOW_SIZE);
                        }
                    }
                }
                this.totalProposals = Math.max(0L, loaded.totalProposals());
                this.pendingCount = Math.max(0L, loaded.pendingCount());
                this.approvedCount = Math.max(0L, loaded.approvedCount());
                this.rejectedCount = Math.max(0L, loaded.rejectedCount());
                this.expiredCount = Math.max(0L, loaded.expiredCount());
                this.failedCount = Math.max(0L, loaded.failedCount());
                if (loaded.subAgentInvocations() != null) {
                    this.subAgentInvocations.putAll(loaded.subAgentInvocations());
                }
                if (loaded.tools() != null) {
                    for (PersistedTool tool : loaded.tools()) {
                        if (tool != null && tool.toolName() != null && !tool.toolName().isBlank()) {
                            ToolAccumulator acc = new ToolAccumulator(tool.toolName());
                            acc.restore(tool);
                            this.toolAccumulators.put(tool.toolName(), acc);
                        }
                    }
                }
                if (loaded.recentTraces() != null) {
                    int cap = properties.getObservability().getMaxRecentTraces();
                    for (RecentTraceItem item : loaded.recentTraces()) {
                        if (item != null && recentTraces.size() < cap) {
                            recentTraces.addLast(item);
                        }
                    }
                }
                if (loaded.pedagogyLabs() != null) {
                    for (PersistedLab row : loaded.pedagogyLabs()) {
                        if (row == null || row.labKey() == null || row.labKey().isBlank()) continue;
                        LabAccumulator acc = pedagogyLabAccumulators.computeIfAbsent(
                                row.labKey(), k -> new LabAccumulator(row.labKey(), row.labLabel()));
                        acc.restore(row);
                    }
                }
                this.semanticCacheHits = Math.max(0L, loaded.semanticCacheHits());
                this.semanticCacheMisses = Math.max(0L, loaded.semanticCacheMisses());
                this.pedagogyAuditedRuns = Math.max(0L, loaded.pedagogyAuditedRuns());
                this.pedagogyPassedRuns = Math.max(0L, loaded.pedagogyPassedRuns());
                this.pedagogyScoreSum = Math.max(0L, loaded.pedagogyScoreSum());
                if (loaded.pedagogyDimEarnedSum() != null) {
                    this.pedagogyDimEarnedSum.putAll(loaded.pedagogyDimEarnedSum());
                }
                if (loaded.pedagogyDimCount() != null) {
                    this.pedagogyDimCount.putAll(loaded.pedagogyDimCount());
                }
            }
        } catch (Exception ex) {
            nextLoadRetryEpochMs = System.currentTimeMillis() + 10_000L;
            snapshotLoaded.set(false);
            log.warn("Failed to load observability snapshot from Redis, keeping in-memory metrics (will retry): {}", ex.getMessage());
        }
    }

    private void persistSnapshotQuietly(PersistedSnapshot snapshot) {
        if (!useRedis() || snapshot == null) {
            return;
        }
        if (!snapshotLoaded.get()) {
            // 首次基线快照尚未成功加载，严禁以内存空值覆盖 Redis 历史统计
            return;
        }
        long debounceMs = properties.getObservability().getPersistDebounceMs();
        if (debounceMs <= 0L) {
            // 零防抖模式（如单测或强制同步场景）：在独立写锁内串行写入，避免并发乱序
            pendingSnapshot.set(snapshot);
            flushPendingSnapshotNow();
            return;
        }
        pendingSnapshot.set(snapshot);
        long now = System.currentTimeMillis();
        long prev = lastPersistEpochMs.get();
        long delay = (prev == 0L || (now - prev) >= debounceMs) ? 0L : Math.max(50L, debounceMs - (now - prev));
        scheduleDeferredPersist(delay);
    }

    private void scheduleDeferredPersist(long delayMs) {
        if (persistScheduled.compareAndSet(false, true)) {
            try {
                persistExecutor.schedule(() -> {
                    persistScheduled.set(false);
                    flushPendingSnapshotNow();
                }, Math.max(0L, delayMs), TimeUnit.MILLISECONDS);
            } catch (Exception ex) {
                persistScheduled.set(false);
            }
        }
    }

    void flushPendingSnapshotNow() {
        if (!useRedis() || !snapshotLoaded.get()) {
            return;
        }
        redisWriteLock.lock();
        try {
            PersistedSnapshot toWrite = pendingSnapshot.getAndSet(null);
            if (toWrite == null) {
                return;
            }
            lastPersistEpochMs.set(System.currentTimeMillis());
            writeSnapshotToRedis(toWrite);
        } finally {
            redisWriteLock.unlock();
        }
    }

    private void writeSnapshotToRedis(PersistedSnapshot snapshot) {
        try {
            String json = snapshotCodec.encode(snapshot);
            redisTemplate.opsForValue().set(
                    redisOverviewKey(),
                    json,
                    properties.getObservability().retentionDuration()
            );
        } catch (Exception ex) {
            log.warn("Failed to persist observability snapshot to Redis (ignored): {}", ex.getMessage());
        }
    }

    @PreDestroy
    public void flushAndShutdown() {
        try {
            flushPendingSnapshotNow();
        } finally {
            persistExecutor.shutdownNow();
        }
    }

    private PersistedSnapshot toPersistedSnapshotLocked() {
        List<PersistedTool> toolList = toolAccumulators.values().stream()
                .map(ToolAccumulator::toPersisted)
                .toList();
        return new PersistedSnapshot(
                totalRuns,
                successRuns,
                failedRuns,
                degradedRuns,
                durationSumMs,
                totalEstimatedTokens,
                socraticRuns,
                feynmanRuns,
                feynmanConvergedCount,
                parallelFanoutRuns,
                fanoutWallClockSumMs,
                workspaceFileOperations,
                List.copyOf(durationSamples),
                totalProposals,
                pendingCount,
                approvedCount,
                rejectedCount,
                expiredCount,
                failedCount,
                Map.copyOf(subAgentInvocations),
                toolList,
                List.copyOf(recentTraces),
                routedRuns,
                prunedToolCallsTotal,
                planRuns,
                Map.copyOf(intentDistribution),
                preValidationRejects,
                transientErrors,
                validationErrors,
                fatalErrors,
                toolRetryAttempts,
                toolRetrySuccesses,
                loopDetections,
                circuitBreaks,
                offloadCount,
                offloadReadCount,
                totalOffloadedChars,
                checkpointSaves,
                steerAppendCount,
                steerRedirectCount,
                steerAbortCount,
                resumeAttempts,
                resumeSuccesses,
                Map.copyOf(stopReasonDistribution),
                scaffoldPlanningTurns,
                scaffoldMonitoringTurns,
                scaffoldAdjustingTurns,
                scaffoldFadedTurns,
                automationBiasInterceptions,
                completedPmaLoops,
                Map.copyOf(scaffoldStageTransitions),
                scaffoldLoadReducedTurns,
                scaffoldMisconceptionTargetedTurns,
                scaffoldExpertiseFastFadeTurns,
                faithfulnessAuditedRuns,
                faithfulnessVerifiedRuns,
                faithfulnessCautionRuns,
                faithfulnessContradictionAlertRuns,
                faithfulnessEntailmentSum,
                faithfulnessContradictionSum,
                faithfulnessNetFidelitySum,
                faithfulnessCoverageSum,
                faithfulnessDirectionInversionCount,
                faithfulnessNegationConflictCount,
                faithfulnessQualifierOmittedCount,
                faithfulnessUnsupportedNumberCount,
                Map.copyOf(scaffoldPedagogicalMoves),
                scaffoldSelfBridgedLoops,
                scaffoldBudgetBailoutLoops,
                scaffoldUserDirectSkipLoops,
                scaffoldConvergedLoopTurnsSum,
                scaffoldConvergedLoopCount,
                cragCorrectCount,
                cragAmbiguousCount,
                cragIncorrectRewrittenCount,
                cragIncorrectFallbackCount,
                patchTriggeredCount,
                patchEmittedCount,
                calibrationTotalChecks,
                calibrationCorrectCount,
                calibrationIllusionCount,
                calibrationUnderconfidentCount,
                calibrationAbsErrorSum,
                calibrationBrierSum,
                compactionTriggeredCount,
                compactionDroppedMessagesTotal,
                compactionCharsBeforeTotal,
                compactionCharsAfterTotal,
                compactionAsyncRuns,
                compactionAsyncSuccesses,
                compactionAsyncFallbacks,
                pedagogyLabAccumulators.values().stream().map(LabAccumulator::toPersisted).toList(),
                semanticCacheHits,
                semanticCacheMisses,
                pedagogyAuditedRuns,
                pedagogyPassedRuns,
                pedagogyScoreSum,
                Map.copyOf(pedagogyDimEarnedSum),
                Map.copyOf(pedagogyDimCount)
        );
    }

    private static void appendBoundedSample(Deque<Long> target, long value, int maxLen) {
        ObservabilitySnapshotCodec.appendBoundedSample(target, value, maxLen);
    }

    private static long computeP95(Deque<Long> samples) {
        return ObservabilitySnapshotCodec.computeP95(samples);
    }

    private static double roundOneDecimal(double val) {
        return ObservabilitySnapshotCodec.roundOneDecimal(val);
    }

    private static double roundFourDecimals(double val) {
        return ObservabilitySnapshotCodec.roundFourDecimals(val);
    }

    private static double finiteOrZero(Double val) {
        return ObservabilitySnapshotCodec.finiteOrZero(val);
    }

    private static final class ToolAccumulator {
        private final String toolName;
        private long calls;
        private long successCalls;
        private long errorCalls;
        private long blockedCalls;
        private long askingCalls;
        private long durationSumMs;
        private final Deque<Long> samples = new ArrayDeque<>();

        ToolAccumulator(String toolName) {
            this.toolName = SanitizedStudioBridge.scrubLine(toolName, 64);
        }

        void record(String status, Long durationMs) {
            calls++;
            String normalized = status == null ? "success" : status.trim().toLowerCase();
            switch (normalized) {
                case "error" -> errorCalls++;
                case "blocked" -> blockedCalls++;
                case "asking" -> askingCalls++;
                default -> successCalls++;
            }
            if (durationMs != null && durationMs >= 0L) {
                durationSumMs += durationMs;
                appendBoundedSample(samples, durationMs, TOOL_DURATION_WINDOW_SIZE);
            }
        }

        void restore(PersistedTool saved) {
            this.calls = Math.max(0L, saved.calls());
            this.successCalls = Math.max(0L, saved.successCalls());
            this.errorCalls = Math.max(0L, saved.errorCalls());
            this.blockedCalls = Math.max(0L, saved.blockedCalls());
            this.askingCalls = Math.max(0L, saved.askingCalls());
            this.durationSumMs = Math.max(0L, saved.durationSumMs());
            if (saved.samples() != null) {
                for (Long v : saved.samples()) {
                    if (v != null && v >= 0L) {
                        appendBoundedSample(samples, v, TOOL_DURATION_WINDOW_SIZE);
                    }
                }
            }
        }

        ToolStat toStat() {
            long okDenominator = calls;
            long nonFailed = successCalls + askingCalls;
            double rate = okDenominator == 0 ? 0.0 : roundOneDecimal((nonFailed * 100.0) / okDenominator);
            long avg = calls == 0 ? 0L : Math.round((double) durationSumMs / calls);
            long p95 = computeP95(samples);
            return new ToolStat(
                    toolName,
                    TOOL_DISPLAY_LABELS.getOrDefault(toolName, toolName),
                    calls,
                    successCalls,
                    errorCalls,
                    blockedCalls,
                    askingCalls,
                    rate,
                    avg,
                    p95
            );
        }

        PersistedTool toPersisted() {
            return new PersistedTool(
                    toolName, calls, successCalls, errorCalls, blockedCalls, askingCalls, durationSumMs, List.copyOf(samples)
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PersistedTool(
            String toolName,
            long calls,
            long successCalls,
            long errorCalls,
            long blockedCalls,
            long askingCalls,
            long durationSumMs,
            List<Long> samples
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PersistedSnapshot(
            long totalRuns,
            long successRuns,
            long failedRuns,
            long degradedRuns,
            long durationSumMs,
            long totalEstimatedTokens,
            long socraticRuns,
            long feynmanRuns,
            long feynmanConvergedCount,
            long parallelFanoutRuns,
            long fanoutWallClockSumMs,
            long workspaceFileOperations,
            List<Long> durationSamples,
            long totalProposals,
            long pendingCount,
            long approvedCount,
            long rejectedCount,
            long expiredCount,
            long failedCount,
            Map<String, Long> subAgentInvocations,
            List<PersistedTool> tools,
            List<RecentTraceItem> recentTraces,
            long routedRuns,
            long prunedToolCallsTotal,
            long planRuns,
            Map<String, Long> intentDistribution,
            long preValidationRejects,
            long transientErrors,
            long validationErrors,
            long fatalErrors,
            long toolRetryAttempts,
            long toolRetrySuccesses,
            long loopDetections,
            long circuitBreaks,
            long offloadCount,
            long offloadReadCount,
            long totalOffloadedChars,
            long checkpointSaves,
            long steerAppendCount,
            long steerRedirectCount,
            long steerAbortCount,
            long resumeAttempts,
            long resumeSuccesses,
            Map<String, Long> stopReasonDistribution,
            long scaffoldPlanningTurns,
            long scaffoldMonitoringTurns,
            long scaffoldAdjustingTurns,
            long scaffoldFadedTurns,
            long automationBiasInterceptions,
            long completedPmaLoops,
            Map<String, Long> scaffoldStageTransitions,
            long scaffoldLoadReducedTurns,
            long scaffoldMisconceptionTargetedTurns,
            long scaffoldExpertiseFastFadeTurns,
            long faithfulnessAuditedRuns,
            long faithfulnessVerifiedRuns,
            long faithfulnessCautionRuns,
            long faithfulnessContradictionAlertRuns,
            double faithfulnessEntailmentSum,
            double faithfulnessContradictionSum,
            double faithfulnessNetFidelitySum,
            double faithfulnessCoverageSum,
            long faithfulnessDirectionInversionCount,
            long faithfulnessNegationConflictCount,
            long faithfulnessQualifierOmittedCount,
            long faithfulnessUnsupportedNumberCount,
            Map<String, Long> scaffoldPedagogicalMoves,
            long scaffoldSelfBridgedLoops,
            long scaffoldBudgetBailoutLoops,
            long scaffoldUserDirectSkipLoops,
            long scaffoldConvergedLoopTurnsSum,
            long scaffoldConvergedLoopCount,
            long cragCorrectCount,
            long cragAmbiguousCount,
            long cragIncorrectRewrittenCount,
            long cragIncorrectFallbackCount,
            long patchTriggeredCount,
            long patchEmittedCount,
            long calibrationTotalChecks,
            long calibrationCorrectCount,
            long calibrationIllusionCount,
            long calibrationUnderconfidentCount,
            double calibrationAbsErrorSum,
            double calibrationBrierSum,
            long compactionTriggeredCount,
            long compactionDroppedMessagesTotal,
            long compactionCharsBeforeTotal,
            long compactionCharsAfterTotal,
            long compactionAsyncRuns,
            long compactionAsyncSuccesses,
            long compactionAsyncFallbacks,
            List<PersistedLab> pedagogyLabs,
            long semanticCacheHits,
            long semanticCacheMisses,
            long pedagogyAuditedRuns,
            long pedagogyPassedRuns,
            long pedagogyScoreSum,
            Map<String, Long> pedagogyDimEarnedSum,
            Map<String, Long> pedagogyDimCount
    ) {
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount,
                Map<String, Long> scaffoldPedagogicalMoves,
                long scaffoldSelfBridgedLoops,
                long scaffoldBudgetBailoutLoops,
                long scaffoldUserDirectSkipLoops,
                long scaffoldConvergedLoopTurnsSum,
                long scaffoldConvergedLoopCount,
                long cragCorrectCount,
                long cragAmbiguousCount,
                long cragIncorrectRewrittenCount,
                long cragIncorrectFallbackCount,
                long patchTriggeredCount,
                long patchEmittedCount,
                long calibrationTotalChecks,
                long calibrationCorrectCount,
                long calibrationIllusionCount,
                long calibrationUnderconfidentCount,
                double calibrationAbsErrorSum,
                double calibrationBrierSum,
                long compactionTriggeredCount,
                long compactionDroppedMessagesTotal,
                long compactionCharsBeforeTotal,
                long compactionCharsAfterTotal,
                long compactionAsyncRuns,
                long compactionAsyncSuccesses,
                long compactionAsyncFallbacks,
                List<PersistedLab> pedagogyLabs
        ) {
            this(
                    totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution, preValidationRejects,
                    transientErrors, validationErrors, fatalErrors, toolRetryAttempts, toolRetrySuccesses,
                    loopDetections, circuitBreaks, offloadCount, offloadReadCount, totalOffloadedChars,
                    checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount, resumeAttempts,
                    resumeSuccesses, stopReasonDistribution, scaffoldPlanningTurns, scaffoldMonitoringTurns,
                    scaffoldAdjustingTurns, scaffoldFadedTurns, automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns,
                    scaffoldExpertiseFastFadeTurns, faithfulnessAuditedRuns, faithfulnessVerifiedRuns,
                    faithfulnessCautionRuns, faithfulnessContradictionAlertRuns, faithfulnessEntailmentSum,
                    faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount,
                    faithfulnessQualifierOmittedCount, faithfulnessUnsupportedNumberCount,
                    scaffoldPedagogicalMoves, scaffoldSelfBridgedLoops, scaffoldBudgetBailoutLoops,
                    scaffoldUserDirectSkipLoops, scaffoldConvergedLoopTurnsSum, scaffoldConvergedLoopCount,
                    cragCorrectCount, cragAmbiguousCount, cragIncorrectRewrittenCount, cragIncorrectFallbackCount,
                    patchTriggeredCount, patchEmittedCount, calibrationTotalChecks, calibrationCorrectCount,
                    calibrationIllusionCount, calibrationUnderconfidentCount, calibrationAbsErrorSum,
                    calibrationBrierSum, compactionTriggeredCount, compactionDroppedMessagesTotal,
                    compactionCharsBeforeTotal, compactionCharsAfterTotal, compactionAsyncRuns,
                    compactionAsyncSuccesses, compactionAsyncFallbacks, pedagogyLabs,
                    0L, 0L, 0L, 0L, 0L, Map.of(), Map.of()
            );
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount,
                Map<String, Long> scaffoldPedagogicalMoves,
                long scaffoldSelfBridgedLoops,
                long scaffoldBudgetBailoutLoops,
                long scaffoldUserDirectSkipLoops,
                long scaffoldConvergedLoopTurnsSum,
                long scaffoldConvergedLoopCount,
                long cragCorrectCount,
                long cragAmbiguousCount,
                long cragIncorrectRewrittenCount,
                long cragIncorrectFallbackCount,
                long patchTriggeredCount,
                long patchEmittedCount,
                long calibrationTotalChecks,
                long calibrationCorrectCount,
                long calibrationIllusionCount,
                long calibrationUnderconfidentCount,
                double calibrationAbsErrorSum,
                double calibrationBrierSum,
                long compactionTriggeredCount,
                long compactionDroppedMessagesTotal,
                long compactionCharsBeforeTotal,
                long compactionCharsAfterTotal,
                long compactionAsyncRuns,
                long compactionAsyncSuccesses,
                long compactionAsyncFallbacks
        ) {
            this(
                    totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution, preValidationRejects,
                    transientErrors, validationErrors, fatalErrors, toolRetryAttempts, toolRetrySuccesses,
                    loopDetections, circuitBreaks, offloadCount, offloadReadCount, totalOffloadedChars,
                    checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount, resumeAttempts,
                    resumeSuccesses, stopReasonDistribution, scaffoldPlanningTurns, scaffoldMonitoringTurns,
                    scaffoldAdjustingTurns, scaffoldFadedTurns, automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns,
                    scaffoldExpertiseFastFadeTurns, faithfulnessAuditedRuns, faithfulnessVerifiedRuns,
                    faithfulnessCautionRuns, faithfulnessContradictionAlertRuns, faithfulnessEntailmentSum,
                    faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount,
                    faithfulnessQualifierOmittedCount, faithfulnessUnsupportedNumberCount,
                    scaffoldPedagogicalMoves, scaffoldSelfBridgedLoops, scaffoldBudgetBailoutLoops,
                    scaffoldUserDirectSkipLoops, scaffoldConvergedLoopTurnsSum, scaffoldConvergedLoopCount,
                    cragCorrectCount, cragAmbiguousCount, cragIncorrectRewrittenCount, cragIncorrectFallbackCount,
                    patchTriggeredCount, patchEmittedCount, calibrationTotalChecks, calibrationCorrectCount,
                    calibrationIllusionCount, calibrationUnderconfidentCount, calibrationAbsErrorSum,
                    calibrationBrierSum, compactionTriggeredCount, compactionDroppedMessagesTotal,
                    compactionCharsBeforeTotal, compactionCharsAfterTotal, compactionAsyncRuns,
                    compactionAsyncSuccesses, compactionAsyncFallbacks, List.of()
            );
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount,
                Map<String, Long> scaffoldPedagogicalMoves,
                long scaffoldSelfBridgedLoops,
                long scaffoldBudgetBailoutLoops,
                long scaffoldUserDirectSkipLoops,
                long scaffoldConvergedLoopTurnsSum,
                long scaffoldConvergedLoopCount,
                long cragCorrectCount,
                long cragAmbiguousCount,
                long cragIncorrectRewrittenCount,
                long cragIncorrectFallbackCount,
                long patchTriggeredCount,
                long patchEmittedCount,
                long calibrationTotalChecks,
                long calibrationCorrectCount,
                long calibrationIllusionCount,
                long calibrationUnderconfidentCount,
                double calibrationAbsErrorSum,
                double calibrationBrierSum
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution, preValidationRejects,
                    transientErrors, validationErrors, fatalErrors, toolRetryAttempts, toolRetrySuccesses,
                    loopDetections, circuitBreaks, offloadCount, offloadReadCount, totalOffloadedChars,
                    checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount, resumeAttempts,
                    resumeSuccesses, stopReasonDistribution, scaffoldPlanningTurns, scaffoldMonitoringTurns,
                    scaffoldAdjustingTurns, scaffoldFadedTurns, automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns,
                    scaffoldExpertiseFastFadeTurns, faithfulnessAuditedRuns, faithfulnessVerifiedRuns,
                    faithfulnessCautionRuns, faithfulnessContradictionAlertRuns, faithfulnessEntailmentSum,
                    faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount,
                    faithfulnessQualifierOmittedCount, faithfulnessUnsupportedNumberCount,
                    scaffoldPedagogicalMoves, scaffoldSelfBridgedLoops, scaffoldBudgetBailoutLoops,
                    scaffoldUserDirectSkipLoops, scaffoldConvergedLoopTurnsSum, scaffoldConvergedLoopCount,
                    cragCorrectCount, cragAmbiguousCount, cragIncorrectRewrittenCount, cragIncorrectFallbackCount,
                    patchTriggeredCount, patchEmittedCount, calibrationTotalChecks, calibrationCorrectCount,
                    calibrationIllusionCount, calibrationUnderconfidentCount, calibrationAbsErrorSum,
                    calibrationBrierSum, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount,
                Map<String, Long> scaffoldPedagogicalMoves,
                long scaffoldSelfBridgedLoops,
                long scaffoldBudgetBailoutLoops,
                long scaffoldUserDirectSkipLoops,
                long scaffoldConvergedLoopTurnsSum,
                long scaffoldConvergedLoopCount,
                long cragCorrectCount,
                long cragAmbiguousCount,
                long cragIncorrectRewrittenCount,
                long cragIncorrectFallbackCount,
                long patchTriggeredCount,
                long patchEmittedCount
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    preValidationRejects, transientErrors, validationErrors, fatalErrors, toolRetryAttempts,
                    toolRetrySuccesses, loopDetections, circuitBreaks, offloadCount, offloadReadCount,
                    totalOffloadedChars, checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount,
                    resumeAttempts, resumeSuccesses, stopReasonDistribution,
                    scaffoldPlanningTurns, scaffoldMonitoringTurns, scaffoldAdjustingTurns, scaffoldFadedTurns,
                    automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns, scaffoldExpertiseFastFadeTurns,
                    faithfulnessAuditedRuns, faithfulnessVerifiedRuns, faithfulnessCautionRuns, faithfulnessContradictionAlertRuns,
                    faithfulnessEntailmentSum, faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount, faithfulnessQualifierOmittedCount,
                    faithfulnessUnsupportedNumberCount, scaffoldPedagogicalMoves, scaffoldSelfBridgedLoops,
                    scaffoldBudgetBailoutLoops, scaffoldUserDirectSkipLoops, scaffoldConvergedLoopTurnsSum,
                    scaffoldConvergedLoopCount, cragCorrectCount, cragAmbiguousCount,
                    cragIncorrectRewrittenCount, cragIncorrectFallbackCount, patchTriggeredCount, patchEmittedCount,
                    0L, 0L, 0L, 0L, 0.0, 0.0);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount,
                Map<String, Long> scaffoldPedagogicalMoves,
                long scaffoldSelfBridgedLoops,
                long scaffoldBudgetBailoutLoops,
                long scaffoldUserDirectSkipLoops,
                long scaffoldConvergedLoopTurnsSum,
                long scaffoldConvergedLoopCount
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    preValidationRejects, transientErrors, validationErrors, fatalErrors, toolRetryAttempts,
                    toolRetrySuccesses, loopDetections, circuitBreaks, offloadCount, offloadReadCount,
                    totalOffloadedChars, checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount,
                    resumeAttempts, resumeSuccesses, stopReasonDistribution,
                    scaffoldPlanningTurns, scaffoldMonitoringTurns, scaffoldAdjustingTurns, scaffoldFadedTurns,
                    automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns, scaffoldExpertiseFastFadeTurns,
                    faithfulnessAuditedRuns, faithfulnessVerifiedRuns, faithfulnessCautionRuns, faithfulnessContradictionAlertRuns,
                    faithfulnessEntailmentSum, faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount, faithfulnessQualifierOmittedCount,
                    faithfulnessUnsupportedNumberCount, scaffoldPedagogicalMoves, scaffoldSelfBridgedLoops,
                    scaffoldBudgetBailoutLoops, scaffoldUserDirectSkipLoops, scaffoldConvergedLoopTurnsSum,
                    scaffoldConvergedLoopCount, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> scaffoldStageTransitions,
                long scaffoldLoadReducedTurns,
                long scaffoldMisconceptionTargetedTurns,
                long scaffoldExpertiseFastFadeTurns,
                long faithfulnessAuditedRuns,
                long faithfulnessVerifiedRuns,
                long faithfulnessCautionRuns,
                long faithfulnessContradictionAlertRuns,
                double faithfulnessEntailmentSum,
                double faithfulnessContradictionSum,
                double faithfulnessNetFidelitySum,
                double faithfulnessCoverageSum,
                long faithfulnessDirectionInversionCount,
                long faithfulnessNegationConflictCount,
                long faithfulnessQualifierOmittedCount,
                long faithfulnessUnsupportedNumberCount
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    preValidationRejects, transientErrors, validationErrors, fatalErrors, toolRetryAttempts,
                    toolRetrySuccesses, loopDetections, circuitBreaks, offloadCount, offloadReadCount,
                    totalOffloadedChars, checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount,
                    resumeAttempts, resumeSuccesses, stopReasonDistribution,
                    scaffoldPlanningTurns, scaffoldMonitoringTurns, scaffoldAdjustingTurns, scaffoldFadedTurns,
                    automationBiasInterceptions, completedPmaLoops,
                    scaffoldStageTransitions, scaffoldLoadReducedTurns, scaffoldMisconceptionTargetedTurns, scaffoldExpertiseFastFadeTurns,
                    faithfulnessAuditedRuns, faithfulnessVerifiedRuns, faithfulnessCautionRuns, faithfulnessContradictionAlertRuns,
                    faithfulnessEntailmentSum, faithfulnessContradictionSum, faithfulnessNetFidelitySum, faithfulnessCoverageSum,
                    faithfulnessDirectionInversionCount, faithfulnessNegationConflictCount, faithfulnessQualifierOmittedCount,
                    faithfulnessUnsupportedNumberCount, Map.of(), 0L, 0L, 0L, 0L, 0L);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution,
                long scaffoldPlanningTurns,
                long scaffoldMonitoringTurns,
                long scaffoldAdjustingTurns,
                long scaffoldFadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    preValidationRejects, transientErrors, validationErrors, fatalErrors, toolRetryAttempts,
                    toolRetrySuccesses, loopDetections, circuitBreaks, offloadCount, offloadReadCount,
                    totalOffloadedChars, checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount,
                    resumeAttempts, resumeSuccesses, stopReasonDistribution,
                    scaffoldPlanningTurns, scaffoldMonitoringTurns, scaffoldAdjustingTurns, scaffoldFadedTurns,
                    automationBiasInterceptions, completedPmaLoops,
                    Map.of(), 0L, 0L, 0L,
                    0L, 0L, 0L, 0L, 0.0, 0.0, 0.0, 0.0, 0L, 0L, 0L, 0L);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution,
                long preValidationRejects,
                long transientErrors,
                long validationErrors,
                long fatalErrors,
                long toolRetryAttempts,
                long toolRetrySuccesses,
                long loopDetections,
                long circuitBreaks,
                long offloadCount,
                long offloadReadCount,
                long totalOffloadedChars,
                long checkpointSaves,
                long steerAppendCount,
                long steerRedirectCount,
                long steerAbortCount,
                long resumeAttempts,
                long resumeSuccesses,
                Map<String, Long> stopReasonDistribution
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    preValidationRejects, transientErrors, validationErrors, fatalErrors, toolRetryAttempts,
                    toolRetrySuccesses, loopDetections, circuitBreaks, offloadCount, offloadReadCount,
                    totalOffloadedChars, checkpointSaves, steerAppendCount, steerRedirectCount, steerAbortCount,
                    resumeAttempts, resumeSuccesses, stopReasonDistribution, 0L, 0L, 0L, 0L, 0L, 0L);
        }
        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns,
                Map<String, Long> intentDistribution
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    routedRuns, prunedToolCallsTotal, planRuns, intentDistribution,
                    0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, Map.of());
        }

        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long fanoutWallClockSumMs,
                long workspaceFileOperations,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, parallelFanoutRuns, fanoutWallClockSumMs,
                    workspaceFileOperations, durationSamples, totalProposals, pendingCount, approvedCount,
                    rejectedCount, expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    0L, 0L, 0L, Map.of());
        }

        public PersistedSnapshot(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long durationSumMs,
                long totalEstimatedTokens,
                long socraticRuns,
                long feynmanRuns,
                long feynmanConvergedCount,
                List<Long> durationSamples,
                long totalProposals,
                long pendingCount,
                long approvedCount,
                long rejectedCount,
                long expiredCount,
                long failedCount,
                Map<String, Long> subAgentInvocations,
                List<PersistedTool> tools,
                List<RecentTraceItem> recentTraces
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, durationSumMs, totalEstimatedTokens,
                    socraticRuns, feynmanRuns, feynmanConvergedCount, 0L, 0L, 0L,
                    durationSamples, totalProposals, pendingCount, approvedCount, rejectedCount,
                    expiredCount, failedCount, subAgentInvocations, tools, recentTraces,
                    0L, 0L, 0L, Map.of());
        }
        @JsonCreator
        public static PersistedSnapshot fromJson(
                @JsonProperty("totalRuns") Long totalRuns,
                @JsonProperty("successRuns") Long successRuns,
                @JsonProperty("failedRuns") Long failedRuns,
                @JsonProperty("degradedRuns") Long degradedRuns,
                @JsonProperty("durationSumMs") Long durationSumMs,
                @JsonProperty("totalEstimatedTokens") Long totalEstimatedTokens,
                @JsonProperty("socraticRuns") Long socraticRuns,
                @JsonProperty("feynmanRuns") Long feynmanRuns,
                @JsonProperty("feynmanConvergedCount") Long feynmanConvergedCount,
                @JsonProperty("parallelFanoutRuns") Long parallelFanoutRuns,
                @JsonProperty("fanoutWallClockSumMs") Long fanoutWallClockSumMs,
                @JsonProperty("workspaceFileOperations") Long workspaceFileOperations,
                @JsonProperty("durationSamples") List<Long> durationSamples,
                @JsonProperty("totalProposals") Long totalProposals,
                @JsonProperty("pendingCount") Long pendingCount,
                @JsonProperty("approvedCount") Long approvedCount,
                @JsonProperty("rejectedCount") Long rejectedCount,
                @JsonProperty("expiredCount") Long expiredCount,
                @JsonProperty("failedCount") Long failedCount,
                @JsonProperty("subAgentInvocations") Map<String, Long> subAgentInvocations,
                @JsonProperty("tools") List<PersistedTool> tools,
                @JsonProperty("recentTraces") List<RecentTraceItem> recentTraces,
                @JsonProperty("routedRuns") Long routedRuns,
                @JsonProperty("prunedToolCallsTotal") Long prunedToolCallsTotal,
                @JsonProperty("planRuns") Long planRuns,
                @JsonProperty("intentDistribution") Map<String, Long> intentDistribution,
                @JsonProperty("preValidationRejects") Long preValidationRejects,
                @JsonProperty("transientErrors") Long transientErrors,
                @JsonProperty("validationErrors") Long validationErrors,
                @JsonProperty("fatalErrors") Long fatalErrors,
                @JsonProperty("toolRetryAttempts") Long toolRetryAttempts,
                @JsonProperty("toolRetrySuccesses") Long toolRetrySuccesses,
                @JsonProperty("loopDetections") Long loopDetections,
                @JsonProperty("circuitBreaks") Long circuitBreaks,
                @JsonProperty("offloadCount") Long offloadCount,
                @JsonProperty("offloadReadCount") Long offloadReadCount,
                @JsonProperty("totalOffloadedChars") Long totalOffloadedChars,
                @JsonProperty("checkpointSaves") Long checkpointSaves,
                @JsonProperty("steerAppendCount") Long steerAppendCount,
                @JsonProperty("steerRedirectCount") Long steerRedirectCount,
                @JsonProperty("steerAbortCount") Long steerAbortCount,
                @JsonProperty("resumeAttempts") Long resumeAttempts,
                @JsonProperty("resumeSuccesses") Long resumeSuccesses,
                @JsonProperty("stopReasonDistribution") Map<String, Long> stopReasonDistribution,
                @JsonProperty("scaffoldPlanningTurns") Long scaffoldPlanningTurns,
                @JsonProperty("scaffoldMonitoringTurns") Long scaffoldMonitoringTurns,
                @JsonProperty("scaffoldAdjustingTurns") Long scaffoldAdjustingTurns,
                @JsonProperty("scaffoldFadedTurns") Long scaffoldFadedTurns,
                @JsonProperty("automationBiasInterceptions") Long automationBiasInterceptions,
                @JsonProperty("completedPmaLoops") Long completedPmaLoops,
                @JsonProperty("scaffoldStageTransitions") Map<String, Long> scaffoldStageTransitions,
                @JsonProperty("scaffoldLoadReducedTurns") Long scaffoldLoadReducedTurns,
                @JsonProperty("scaffoldMisconceptionTargetedTurns") Long scaffoldMisconceptionTargetedTurns,
                @JsonProperty("scaffoldExpertiseFastFadeTurns") Long scaffoldExpertiseFastFadeTurns,
                @JsonProperty("faithfulnessAuditedRuns") Long faithfulnessAuditedRuns,
                @JsonProperty("faithfulnessVerifiedRuns") Long faithfulnessVerifiedRuns,
                @JsonProperty("faithfulnessCautionRuns") Long faithfulnessCautionRuns,
                @JsonProperty("faithfulnessContradictionAlertRuns") Long faithfulnessContradictionAlertRuns,
                @JsonProperty("faithfulnessEntailmentSum") Double faithfulnessEntailmentSum,
                @JsonProperty("faithfulnessContradictionSum") Double faithfulnessContradictionSum,
                @JsonProperty("faithfulnessNetFidelitySum") Double faithfulnessNetFidelitySum,
                @JsonProperty("faithfulnessCoverageSum") Double faithfulnessCoverageSum,
                @JsonProperty("faithfulnessDirectionInversionCount") Long faithfulnessDirectionInversionCount,
                @JsonProperty("faithfulnessNegationConflictCount") Long faithfulnessNegationConflictCount,
                @JsonProperty("faithfulnessQualifierOmittedCount") Long faithfulnessQualifierOmittedCount,
                @JsonProperty("faithfulnessUnsupportedNumberCount") Long faithfulnessUnsupportedNumberCount,
                @JsonProperty("scaffoldPedagogicalMoves") Map<String, Long> scaffoldPedagogicalMoves,
                @JsonProperty("scaffoldSelfBridgedLoops") Long scaffoldSelfBridgedLoops,
                @JsonProperty("scaffoldBudgetBailoutLoops") Long scaffoldBudgetBailoutLoops,
                @JsonProperty("scaffoldUserDirectSkipLoops") Long scaffoldUserDirectSkipLoops,
                @JsonProperty("scaffoldConvergedLoopTurnsSum") Long scaffoldConvergedLoopTurnsSum,
                @JsonProperty("scaffoldConvergedLoopCount") Long scaffoldConvergedLoopCount,
                @JsonProperty("cragCorrectCount") Long cragCorrectCount,
                @JsonProperty("cragAmbiguousCount") Long cragAmbiguousCount,
                @JsonProperty("cragIncorrectRewrittenCount") Long cragIncorrectRewrittenCount,
                @JsonProperty("cragIncorrectFallbackCount") Long cragIncorrectFallbackCount,
                @JsonProperty("patchTriggeredCount") Long patchTriggeredCount,
                @JsonProperty("patchEmittedCount") Long patchEmittedCount,
                @JsonProperty("calibrationTotalChecks") Long calibrationTotalChecks,
                @JsonProperty("calibrationCorrectCount") Long calibrationCorrectCount,
                @JsonProperty("calibrationIllusionCount") Long calibrationIllusionCount,
                @JsonProperty("calibrationUnderconfidentCount") Long calibrationUnderconfidentCount,
                @JsonProperty("calibrationAbsErrorSum") Double calibrationAbsErrorSum,
                @JsonProperty("calibrationBrierSum") Double calibrationBrierSum,
                @JsonProperty("compactionTriggeredCount") Long compactionTriggeredCount,
                @JsonProperty("compactionDroppedMessagesTotal") Long compactionDroppedMessagesTotal,
                @JsonProperty("compactionCharsBeforeTotal") Long compactionCharsBeforeTotal,
                @JsonProperty("compactionCharsAfterTotal") Long compactionCharsAfterTotal,
                @JsonProperty("compactionAsyncRuns") Long compactionAsyncRuns,
                @JsonProperty("compactionAsyncSuccesses") Long compactionAsyncSuccesses,
                @JsonProperty("compactionAsyncFallbacks") Long compactionAsyncFallbacks,
                @JsonProperty("pedagogyLabs") List<PersistedLab> pedagogyLabs,
                @JsonProperty("semanticCacheHits") Long semanticCacheHits,
                @JsonProperty("semanticCacheMisses") Long semanticCacheMisses,
                @JsonProperty("pedagogyAuditedRuns") Long pedagogyAuditedRuns,
                @JsonProperty("pedagogyPassedRuns") Long pedagogyPassedRuns,
                @JsonProperty("pedagogyScoreSum") Long pedagogyScoreSum,
                @JsonProperty("pedagogyDimEarnedSum") Map<String, Long> pedagogyDimEarnedSum,
                @JsonProperty("pedagogyDimCount") Map<String, Long> pedagogyDimCount
        ) {
            return new PersistedSnapshot(
                    zeroIfNull(totalRuns),
                    zeroIfNull(successRuns),
                    zeroIfNull(failedRuns),
                    zeroIfNull(degradedRuns),
                    zeroIfNull(durationSumMs),
                    zeroIfNull(totalEstimatedTokens),
                    zeroIfNull(socraticRuns),
                    zeroIfNull(feynmanRuns),
                    zeroIfNull(feynmanConvergedCount),
                    zeroIfNull(parallelFanoutRuns),
                    zeroIfNull(fanoutWallClockSumMs),
                    zeroIfNull(workspaceFileOperations),
                    durationSamples == null ? List.of() : durationSamples,
                    zeroIfNull(totalProposals),
                    zeroIfNull(pendingCount),
                    zeroIfNull(approvedCount),
                    zeroIfNull(rejectedCount),
                    zeroIfNull(expiredCount),
                    zeroIfNull(failedCount),
                    subAgentInvocations == null ? Map.of() : subAgentInvocations,
                    tools == null ? List.of() : tools,
                    recentTraces == null ? List.of() : recentTraces,
                    zeroIfNull(routedRuns),
                    zeroIfNull(prunedToolCallsTotal),
                    zeroIfNull(planRuns),
                    intentDistribution == null ? Map.of() : intentDistribution,
                    zeroIfNull(preValidationRejects),
                    zeroIfNull(transientErrors),
                    zeroIfNull(validationErrors),
                    zeroIfNull(fatalErrors),
                    zeroIfNull(toolRetryAttempts),
                    zeroIfNull(toolRetrySuccesses),
                    zeroIfNull(loopDetections),
                    zeroIfNull(circuitBreaks),
                    zeroIfNull(offloadCount),
                    zeroIfNull(offloadReadCount),
                    zeroIfNull(totalOffloadedChars),
                    zeroIfNull(checkpointSaves),
                    zeroIfNull(steerAppendCount),
                    zeroIfNull(steerRedirectCount),
                    zeroIfNull(steerAbortCount),
                    zeroIfNull(resumeAttempts),
                    zeroIfNull(resumeSuccesses),
                    stopReasonDistribution == null ? Map.of() : stopReasonDistribution,
                    zeroIfNull(scaffoldPlanningTurns),
                    zeroIfNull(scaffoldMonitoringTurns),
                    zeroIfNull(scaffoldAdjustingTurns),
                    zeroIfNull(scaffoldFadedTurns),
                    zeroIfNull(automationBiasInterceptions),
                    zeroIfNull(completedPmaLoops),
                    scaffoldStageTransitions == null ? Map.of() : scaffoldStageTransitions,
                    zeroIfNull(scaffoldLoadReducedTurns),
                    zeroIfNull(scaffoldMisconceptionTargetedTurns),
                    zeroIfNull(scaffoldExpertiseFastFadeTurns),
                    zeroIfNull(faithfulnessAuditedRuns),
                    zeroIfNull(faithfulnessVerifiedRuns),
                    zeroIfNull(faithfulnessCautionRuns),
                    zeroIfNull(faithfulnessContradictionAlertRuns),
                    zeroDoubleIfNull(faithfulnessEntailmentSum),
                    zeroDoubleIfNull(faithfulnessContradictionSum),
                    zeroDoubleIfNull(faithfulnessNetFidelitySum),
                    zeroDoubleIfNull(faithfulnessCoverageSum),
                    zeroIfNull(faithfulnessDirectionInversionCount),
                    zeroIfNull(faithfulnessNegationConflictCount),
                    zeroIfNull(faithfulnessQualifierOmittedCount),
                    zeroIfNull(faithfulnessUnsupportedNumberCount),
                    scaffoldPedagogicalMoves == null ? Map.of() : scaffoldPedagogicalMoves,
                    zeroIfNull(scaffoldSelfBridgedLoops),
                    zeroIfNull(scaffoldBudgetBailoutLoops),
                    zeroIfNull(scaffoldUserDirectSkipLoops),
                    zeroIfNull(scaffoldConvergedLoopTurnsSum),
                    zeroIfNull(scaffoldConvergedLoopCount),
                    zeroIfNull(cragCorrectCount),
                    zeroIfNull(cragAmbiguousCount),
                    zeroIfNull(cragIncorrectRewrittenCount),
                    zeroIfNull(cragIncorrectFallbackCount),
                    zeroIfNull(patchTriggeredCount),
                    zeroIfNull(patchEmittedCount),
                    zeroIfNull(calibrationTotalChecks),
                    zeroIfNull(calibrationCorrectCount),
                    zeroIfNull(calibrationIllusionCount),
                    zeroIfNull(calibrationUnderconfidentCount),
                    zeroDoubleIfNull(calibrationAbsErrorSum),
                    zeroDoubleIfNull(calibrationBrierSum),
                    zeroIfNull(compactionTriggeredCount),
                    zeroIfNull(compactionDroppedMessagesTotal),
                    zeroIfNull(compactionCharsBeforeTotal),
                    zeroIfNull(compactionCharsAfterTotal),
                    zeroIfNull(compactionAsyncRuns),
                    zeroIfNull(compactionAsyncSuccesses),
                    zeroIfNull(compactionAsyncFallbacks),
                    pedagogyLabs == null ? List.of() : pedagogyLabs,
                    zeroIfNull(semanticCacheHits),
                    zeroIfNull(semanticCacheMisses),
                    zeroIfNull(pedagogyAuditedRuns),
                    zeroIfNull(pedagogyPassedRuns),
                    zeroIfNull(pedagogyScoreSum),
                    pedagogyDimEarnedSum == null ? Map.of() : pedagogyDimEarnedSum,
                    pedagogyDimCount == null ? Map.of() : pedagogyDimCount
            );
        }

        private static long zeroIfNull(Long val) {
            return val == null ? 0L : val;
        }

        private static double zeroDoubleIfNull(Double val) {
            return (val == null || !Double.isFinite(val)) ? 0.0 : val;
        }
    }
}
