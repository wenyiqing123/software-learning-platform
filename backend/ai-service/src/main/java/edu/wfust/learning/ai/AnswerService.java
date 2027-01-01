package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Compatibility facade for interactive answers, comparisons and SSE callers. */
@Service
public class AnswerService {
    private final AiModelClient modelClient;
    private final PythonKnowledgeClient knowledgeClient;
    private final PromptStrategy promptStrategy;
    private final ComparisonExecutor comparisons;
    private final GroundedRankedAnswer groundedRanked;
    private QaStrategySelector strategySelector = QaStrategySelector.defaultSelector();
    private GroundedRankedAnswer dedicatedGroundedRanked;
    private AiModelClient dedicatedRankedModel;
    private RankedModelSettings rankedModelSettings;
    private AiModelClient matrixBaseModelClient;
    private AiModelClient matrixAdapterModelClient;
    private GroundedRankedAnswer matrixBaseGroundedAnswer;
    private GroundedRankedAnswer matrixAdapterGroundedAnswer;
    private volatile edu.wfust.learning.ai.agent.TutorAgentOrchestrator tutorAgentOrchestrator;
    private volatile edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceFileService;
    private volatile edu.wfust.learning.ai.agent.AgentScopeProperties agentScopeProperties;
    private volatile edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher;
    private volatile edu.wfust.learning.ai.cache.SemanticTutorCache semanticTutorCache;
    private volatile edu.wfust.learning.ai.agent.AgentObservabilityStore observabilityStore;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AnswerService.class);
    private static final int MAX_CAPABILITY_CACHE_ENTRIES = 32;
    private static final int FALLBACK_HISTORY_LIMIT = 4;
    private static final int FALLBACK_HISTORY_ITEM_MAX_CHARS = 260;
    private final ConcurrentHashMap<String, Boolean> toolCallingUnsupportedEndpoints = new ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTutorAgentOrchestrator(edu.wfust.learning.ai.agent.TutorAgentOrchestrator tutorAgentOrchestrator) {
        this.tutorAgentOrchestrator = tutorAgentOrchestrator;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkspaceFileService(edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceFileService) {
        this.workspaceFileService = workspaceFileService;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAgentScopeProperties(edu.wfust.learning.ai.agent.AgentScopeProperties agentScopeProperties) {
        this.agentScopeProperties = agentScopeProperties;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setBulkheadDispatcher(edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher) {
        this.bulkheadDispatcher = bulkheadDispatcher;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setSemanticTutorCache(edu.wfust.learning.ai.cache.SemanticTutorCache semanticTutorCache) {
        this.semanticTutorCache = semanticTutorCache;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setObservabilityStore(edu.wfust.learning.ai.agent.AgentObservabilityStore observabilityStore) {
        this.observabilityStore = observabilityStore;
    }

    boolean isSemanticCacheable(AnswerRequest request) {
        return semanticTutorCache != null && semanticTutorCache.isCacheable(request);
    }

    java.util.Optional<AnswerResponse> lookupSemanticCache(AnswerRequest request) {
        if (!isSemanticCacheable(request)) {
            return java.util.Optional.empty();
        }
        var cached = semanticTutorCache.get(request);
        if (observabilityStore != null) {
            observabilityStore.recordSemanticCache(cached.isPresent());
        }
        return cached.map(resp -> resp.withSemanticCacheHit(true));
    }

    void storeSemanticCache(AnswerRequest request, AnswerResponse response) {
        if (!isSemanticCacheable(request) || response == null) {
            return;
        }
        if ((response.error() != null && !response.error().isBlank())
                || (response.errorCode() != null && !response.errorCode().isBlank())
                || Boolean.TRUE.equals(response.resumable())) {
            return;
        }
        semanticTutorCache.put(request, response.withSemanticCacheHit(false));
    }

    public boolean isAgentScopeEnabled() {
        return tutorAgentOrchestrator != null && tutorAgentOrchestrator.isEnabled();
    }

    boolean shouldUseAgentScope(AnswerRequest request) {
        return request != null && isAgentScopeEnabled();
    }

    boolean isToollessFallbackEnabled() {
        return tutorAgentOrchestrator != null && tutorAgentOrchestrator.isFallbackToToollessEnabled();
    }

    boolean shouldAttemptAgentScope(AnswerRequest request) {
        return shouldUseAgentScope(request) && !(isToollessFallbackEnabled() && isEndpointMarkedToolUnsupported());
    }

    boolean isEndpointMarkedToolUnsupported() {
        return Boolean.TRUE.equals(toolCallingUnsupportedEndpoints.get(currentModelEndpointKey()));
    }

    void markEndpointToolUnsupported() {
        if (toolCallingUnsupportedEndpoints.size() >= MAX_CAPABILITY_CACHE_ENTRIES) {
            toolCallingUnsupportedEndpoints.clear();
        }
        toolCallingUnsupportedEndpoints.put(currentModelEndpointKey(), Boolean.TRUE);
    }

    private String currentModelEndpointKey() {
        ModelSettings settings = modelClient == null ? null : modelClient.settings();
        String baseUrl = settings == null || settings.baseUrl() == null ? "" : settings.baseUrl().trim();
        String model = settings == null || settings.model() == null ? "" : settings.model().trim();
        return baseUrl + "|" + model;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AnswerService(@org.springframework.beans.factory.annotation.Qualifier("aiModelClient") AiModelClient modelClient,
                         PythonKnowledgeClient knowledgeClient, PromptStrategy promptStrategy,
                         ComparisonExecutor comparisons,
                         @org.springframework.beans.factory.annotation.Qualifier("defaultGroundedRankedAnswer") GroundedRankedAnswer groundedRanked) {
        this.modelClient = modelClient;
        this.knowledgeClient = knowledgeClient;
        this.promptStrategy = promptStrategy;
        this.comparisons = comparisons;
        this.groundedRanked = groundedRanked;
    }

    AnswerService(AiModelClient modelClient, PythonKnowledgeClient knowledgeClient, PromptStrategy promptStrategy,
                  ComparisonExecutor comparisons, GroundedRankedAnswer groundedRanked,
                  GroundedRankedAnswer dedicatedGroundedRanked, AiModelClient dedicatedRankedModel) {
        this(modelClient, knowledgeClient, promptStrategy, comparisons, groundedRanked);
        this.dedicatedGroundedRanked = dedicatedGroundedRanked;
        this.dedicatedRankedModel = dedicatedRankedModel;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("rankedGroundedRankedAnswer")
    void setDedicatedGroundedRanked(GroundedRankedAnswer value) { this.dedicatedGroundedRanked = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("rankedModelClient")
    void setDedicatedRankedModel(AiModelClient value) { this.dedicatedRankedModel = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRankedModelSettings(RankedModelSettings value) { this.rankedModelSettings = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("matrixBaseModelClient")
    void setMatrixBaseModelClient(AiModelClient value) { this.matrixBaseModelClient = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("matrixAdapterModelClient")
    void setMatrixAdapterModelClient(AiModelClient value) { this.matrixAdapterModelClient = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("matrixBaseGroundedRankedAnswer")
    void setMatrixBaseGroundedAnswer(GroundedRankedAnswer value) { this.matrixBaseGroundedAnswer = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.beans.factory.annotation.Qualifier("matrixAdapterGroundedRankedAnswer")
    void setMatrixAdapterGroundedAnswer(GroundedRankedAnswer value) { this.matrixAdapterGroundedAnswer = value; }
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStrategySelector(QaStrategySelector value) { if (value != null) this.strategySelector = value; }

    public ModelSettings settings() { return modelClient.settings(); }
    public void requireConfigured() { modelClient.requireConfigured(); }
    public void requireInteractive(AnswerRequest request) {
        if (request.mode().experimentOnly()) throw AiFailure.interactiveMode();
        requireConfigured();
    }

    public Map<String, Object> rankedModelInfo() {
        RankedModelSettings settings = rankedModelSettings;
        boolean enabled = settings != null && settings.enabled();
        boolean configured = settings != null && settings.configured();
        String model = settings == null ? "qwen35-ranked-lora" : settings.modelSettings().model();
        Map<String, Object> info = new java.util.LinkedHashMap<>();
        info.put("rankedModelEnabled", enabled);
        info.put("rankedModelConfigured", configured);
        info.put("rankedModel", model);
        info.put("rankedModelStatus", !enabled ? "DISABLED" : configured ? "CONFIGURED" : "NOT_CONFIGURED");
        boolean matrixEnabled = settings != null && settings.matrixEnabled();
        boolean matrixConfigured = settings != null && settings.matrixConfigured()
                && matrixBaseModelClient != null && matrixAdapterModelClient != null
                && matrixBaseGroundedAnswer != null && matrixAdapterGroundedAnswer != null;
        info.put("qwenMatrixEnabled", matrixEnabled);
        info.put("qwenMatrixConfigured", matrixConfigured);
        info.put("qwenMatrixStatus", !matrixEnabled ? "DISABLED" : matrixConfigured ? "CONFIGURED" : "NOT_CONFIGURED");
        if (matrixEnabled) {
            info.put("qwenMatrixBaseModel", settings.baseModel());
            info.put("qwenMatrixAdapterModel", model);
        }
        return Map.copyOf(info);
    }

    public PreparedAnswer prepare(AnswerRequest request) {
        requireInteractive(request);
        boolean skipKnowledgeLookup = request.mode() == QaMode.DIRECT
                || (request.hasAttachments() && request.question().isBlank());
        AnswerSnapshot snapshot = skipKnowledgeLookup ? AnswerSnapshot.direct()
                : preparation().retrieveSnapshot(request, false);
        if (snapshot.failure() != null) throw snapshot.failure();
        return preparation().prepare(request, snapshot, null);
    }

    public AnswerResponse answer(AnswerRequest request) { return answer(request, null, null); }

    public AnswerResponse answer(AnswerRequest request, String userId, String authorizationHeader) {
        requireInteractive(request);
        var cached = lookupSemanticCache(request);
        if (cached.isPresent()) {
            return cached.get();
        }
        AnswerResponse produced;
        if (shouldUseAgentScope(request)) {
            if (!shouldAttemptAgentScope(request)) {
                produced = executeToollessFallbackSync(request, userId, null, 0L,
                        "当前本地模型不支持工具调用，已自动切换为知识与附件直答模式。");
            } else {
                try {
                    produced = tutorAgentOrchestrator.executeSync(request, userId, authorizationHeader);
                } catch (RuntimeException exception) {
                    if (isToollessFallbackEnabled() && AiFailure.isToolCallingUnsupported(exception)) {
                        markEndpointToolUnsupported();
                        produced = executeToollessFallbackSync(request, userId, null, 0L,
                                "检测到当前模型端点不支持工具调用，已自动切换为知识与附件直答模式。");
                    } else if (exception instanceof AiFailure known) {
                        throw known;
                    } else if (AiFailure.hasCauseType(exception,
                            edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException.class)) {
                        throw AiFailure.knowledge(exception);
                    } else {
                        throw AiFailure.model(exception);
                    }
                }
            }
        } else {
            produced = execution().execute(prepare(request), false);
        }
        storeSemanticCache(request, produced);
        return produced;
    }

    PreparedAnswer prepareToollessFallback(
            AnswerRequest request,
            edu.wfust.learning.ai.client.PythonKnowledgeResponse alreadyProbed,
            long alreadyElapsedMs
    ) {
        requireInteractive(request);
        AnswerSnapshot snapshot;
        if (alreadyProbed != null) {
            String id = UUID.randomUUID().toString();
            snapshot = new AnswerSnapshot(
                    alreadyProbed, id, UUID.randomUUID().toString(),
                    Math.max(0L, alreadyElapsedMs), null, 20, false);
        } else {
            boolean skipKnowledgeLookup = request.mode() == QaMode.DIRECT
                    || (request.hasAttachments() && request.question().isBlank());
            snapshot = skipKnowledgeLookup ? AnswerSnapshot.direct()
                    : preparation().retrieveSnapshot(request, false);
            if (snapshot.failure() != null) {
                if (request.hasAttachments()) {
                    snapshot = AnswerSnapshot.direct();
                } else {
                    throw snapshot.failure();
                }
            }
        }
        return preparation().prepare(request, snapshot, null);
    }

    Flux<ChatResponse> streamToollessFallback(PreparedAnswer prepared) {
        AnswerRequest request = prepared.request();
        return execution().streamInteractiveFallback(
                prepared,
                buildFallbackHistoryPrefix(request),
                Boolean.TRUE.equals(request.socraticMode())
        );
    }

    AnswerResponse completedToollessFallback(
            PreparedAnswer prepared,
            String rawAnswer,
            long totalMs,
            long generationMs,
            AnswerResponse.TokenUsage usage,
            String fallbackReason
    ) {
        return completedToollessFallback(prepared, null, rawAnswer, totalMs, generationMs, usage, fallbackReason, null);
    }

    AnswerResponse completedToollessFallback(
            PreparedAnswer prepared,
            String userId,
            String rawAnswer,
            long totalMs,
            long generationMs,
            AnswerResponse.TokenUsage usage,
            String fallbackReason,
            java.util.function.BiConsumer<String, Map<String, Object>> traceEmitter
    ) {
        AnswerResponse base = execution().completed(prepared, rawAnswer, totalMs, generationMs, usage);
        return sanitizeFallbackResponse(base, prepared, userId, fallbackReason, traceEmitter);
    }

    AnswerResponse sanitizeFallbackResponse(
            AnswerResponse base,
            PreparedAnswer prepared,
            String fallbackReason
    ) {
        return sanitizeFallbackResponse(base, prepared, null, fallbackReason, null);
    }

    AnswerResponse sanitizeFallbackResponse(
            AnswerResponse base,
            PreparedAnswer prepared,
            String userId,
            String fallbackReason,
            java.util.function.BiConsumer<String, Map<String, Object>> traceEmitter
    ) {
        int tripleCount = base.triples() == null ? 0 : base.triples().size();
        String scrubbed = edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware.scrubAssistantOutput(
                        edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware.scrubModelOutput(base.answer())));
        String cited = edu.wfust.learning.ai.agent.TutorAgentOrchestrator
                .sanitizeOutOfRangeCitations(scrubbed, tripleCount);
        String cleanAnswer = WorkspaceArtifactIntent.collapseRepetitiveLines(cited);
        long generationMs = base.timings() == null ? 0L : Math.max(0L, base.timings().generationMs());
        String summary = fallbackReason == null || fallbackReason.isBlank()
                ? "当前本地模型不支持工具调用，已自动切换为知识与附件直答模式。"
                : fallbackReason;
        var traceSteps = new java.util.ArrayList<edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep>();
        traceSteps.add(new edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep(
                "fallback-toolless",
                "agent",
                "TutorFallback",
                null,
                "completed",
                "degraded",
                summary,
                generationMs
        ));
        var writeResult = persistFallbackWorkspaceArtifactIfRequested(
                prepared == null ? null : prepared.request(), userId, cleanAnswer, base.entities());
        if (writeResult != null) {
            traceSteps.add(new edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep(
                    "fallback-workspace-write",
                    "tool",
                    "TutorFallback",
                    edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools.TOOL_WRITE_FILE,
                    "completed",
                    "success",
                    "已自动将学习产物写入工作区「" + writeResult.file().filename()
                            + "」（v" + writeResult.file().revision() + "）",
                    0L
            ));
            if (traceEmitter != null) {
                traceEmitter.accept("workspace_file_updated", writeResult.sseEvent().toSseMap());
            }
        }
        return new AnswerResponse(
                base.question(),
                base.mode(),
                cleanAnswer,
                base.entities(),
                base.triples(),
                base.hasEvidence(),
                base.latencyMs(),
                null,
                base.error(),
                base.provenance(),
                base.timings(),
                base.usage(),
                base.errorCode(),
                base.grounding(),
                base.experimentType(),
                base.modelVariant(),
                base.resultKey(),
                base.knowledgeMatched(),
                "agentscope-v3-toolless-fallback",
                prepared != null && Boolean.TRUE.equals(prepared.request().socraticMode()),
                List.copyOf(traceSteps),
                List.of()
        );
    }

    private edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceWriteResult persistFallbackWorkspaceArtifactIfRequested(
            AnswerRequest request,
            String userId,
            String cleanAnswer,
            List<edu.wfust.learning.ai.client.PythonEntity> entities
    ) {
        if (workspaceFileService == null
                || userId == null || userId.isBlank() || "anonymous".equals(userId)
                || request == null || request.sessionId() == null || request.sessionId().isBlank()
                || cleanAnswer == null || cleanAnswer.isBlank()
                || AnswerExecutionCoordinator.ZERO_EVIDENCE_ANSWER.equals(cleanAnswer.strip())) {
            return null;
        }
        if (agentScopeProperties != null
                && (!agentScopeProperties.getWorkspace().isEnabled()
                || agentScopeProperties.getWorkspace().isAskBeforeWrite())) {
            return null;
        }
        var intentOpt = WorkspaceArtifactIntent.detect(request.question(), entities);
        if (intentOpt.isEmpty()) {
            return null;
        }
        WorkspaceArtifactIntent intent = intentOpt.get();
        String normalizedContent = WorkspaceArtifactIntent.normalizeArtifactContent(cleanAnswer, intent.extension());
        if (normalizedContent.isBlank()) {
            return null;
        }
        try {
            return workspaceFileService.writeFile(
                    userId, request.sessionId(), intent.filename(), normalizedContent, intent.summary());
        } catch (RuntimeException ex) {
            log.warn("Fallback workspace artifact write skipped (user={}, session={}, file={}): {}",
                    userId, request.sessionId(), intent.filename(), ex.getMessage());
            return null;
        }
    }

    private AnswerResponse executeToollessFallbackSync(
            AnswerRequest request,
            String userId,
            edu.wfust.learning.ai.client.PythonKnowledgeResponse alreadyProbed,
            long alreadyElapsedMs,
            String fallbackReason
    ) {
        PreparedAnswer prepared = prepareToollessFallback(request, alreadyProbed, alreadyElapsedMs);
        AnswerResponse base = execution().executeInteractiveFallback(
                prepared,
                buildFallbackHistoryPrefix(request),
                Boolean.TRUE.equals(request.socraticMode())
        );
        return sanitizeFallbackResponse(base, prepared, userId, fallbackReason, null);
    }

    private String buildFallbackHistoryPrefix(AnswerRequest request) {
        if (request == null || request.historyMessages() == null || request.historyMessages().isEmpty()) {
            return null;
        }
        List<String> items = request.historyMessages();
        int from = Math.max(0, items.size() - FALLBACK_HISTORY_LIMIT);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < items.size(); i++) {
            String raw = items.get(i);
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String clean = edu.wfust.learning.ai.agent.InputGuardAndBudgetMiddleware
                    .neutralizeClosingDelimiters(raw.strip().replaceAll("\\s+", " "));
            if (clean.length() > FALLBACK_HISTORY_ITEM_MAX_CHARS) {
                clean = clean.substring(0, FALLBACK_HISTORY_ITEM_MAX_CHARS) + "...";
            }
            if (sb.isEmpty()) {
                sb.append("近期对话上下文（仅供参考，请结合当前问题与附件作答）：");
            }
            sb.append("\n- ").append(clean);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    edu.wfust.learning.ai.client.PythonKnowledgeResponse probeAgentKnowledge(AnswerRequest request) {
        if (tutorAgentOrchestrator == null) {
            return null;
        }
        return tutorAgentOrchestrator.probeInitialKnowledge(request);
    }

    reactor.core.Disposable streamWithAgentScope(
            AnswerRequest request,
            String userId,
            String authorizationHeader,
            edu.wfust.learning.ai.client.PythonKnowledgeResponse initialKnowledge,
            long startedAt,
            long retrievalMs,
            java.time.Duration timeoutBudget,
            java.util.function.BiConsumer<String, Map<String, Object>> traceEmitter,
            java.util.function.Consumer<String> deltaConsumer,
            java.util.function.Consumer<AnswerResponse> completeConsumer,
            java.util.function.Consumer<Throwable> errorConsumer
    ) {
        return tutorAgentOrchestrator.executeStream(
                request, userId, authorizationHeader, initialKnowledge, startedAt, retrievalMs,
                timeoutBudget, traceEmitter, deltaConsumer, completeConsumer, errorConsumer);
    }
    boolean isInteractiveZeroEvidence(PreparedAnswer prepared) { return execution().isInteractiveZeroEvidence(prepared); }
    AnswerResponse zeroEvidenceResponse(PreparedAnswer prepared) { return execution().zeroEvidenceResponse(prepared); }
    boolean usesDedicatedRankedModel(PreparedAnswer prepared) { return execution().usesDedicatedRankedModel(prepared); }
    AnswerResponse executePrepared(PreparedAnswer prepared) { return execution().execute(prepared, false); }
    public Flux<ChatResponse> stream(PreparedAnswer prepared) { return execution().stream(prepared); }
    public AnswerResponse completed(PreparedAnswer prepared, String answer, long totalMs, long generationMs,
                                    AnswerResponse.TokenUsage usage) { return execution().completed(prepared, answer, totalMs, generationMs, usage); }
    public List<AnswerResponse> compare(String question) { return compare(question, false); }
    public List<AnswerResponse> compare(String question, boolean includeAblations) {
        if (bulkheadDispatcher != null) {
            return bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.COMPARE_EXPERIMENT,
                    () -> comparison().compare(question, includeAblations, this::requireConfigured));
        }
        return comparison().compare(question, includeAblations, this::requireConfigured);
    }
    public List<AnswerResponse> compareQwenMatrix(String question) {
        if (bulkheadDispatcher != null) {
            return bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.COMPARE_EXPERIMENT,
                    () -> comparison().compareQwenMatrix(question));
        }
        return comparison().compareQwenMatrix(question);
    }
    public List<AnswerResponse> compareLiterature(String question) {
        if (bulkheadDispatcher != null) {
            return bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.COMPARE_EXPERIMENT,
                    () -> comparison().compareLiterature(question, this::requireConfigured));
        }
        return comparison().compareLiterature(question, this::requireConfigured);
    }

    public List<AnswerResponse> comparePedagogicalStrategy(String question) {
        if (bulkheadDispatcher != null) {
            return bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.COMPARE_EXPERIMENT,
                    () -> comparison().comparePedagogicalStrategy(question, this::requireConfigured));
        }
        return comparison().comparePedagogicalStrategy(question, this::requireConfigured);
    }

    private AnswerPreparationCoordinator preparation() {
        return new AnswerPreparationCoordinator(knowledgeClient, promptStrategy, modelClient,
                dedicatedRankedModel, dedicatedGroundedRanked);
    }
    private AnswerExecutionCoordinator execution() {
        return new AnswerExecutionCoordinator(modelClient, promptStrategy, groundedRanked, strategySelector,
                dedicatedRankedModel, dedicatedGroundedRanked, matrixBaseModelClient, matrixAdapterModelClient,
                matrixBaseGroundedAnswer, matrixAdapterGroundedAnswer);
    }
    private AnswerComparisonCoordinator comparison() {
        return new AnswerComparisonCoordinator(comparisons, preparation(), execution(), rankedModelSettings,
                matrixBaseModelClient, matrixAdapterModelClient, matrixBaseGroundedAnswer, matrixAdapterGroundedAnswer);
    }

    static long elapsedMs(long startedAt) { return Math.max(0, (System.nanoTime() - startedAt) / 1_000_000); }
    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    public record PreparedAnswer(AnswerRequest request, String prompt, edu.wfust.learning.ai.client.PythonKnowledgeResponse knowledge,
                                 AnswerResponse.Provenance provenance, long retrievalMs,
                                 List<org.springframework.ai.content.Media> media) {
        public PreparedAnswer(AnswerRequest request, String prompt,
                              edu.wfust.learning.ai.client.PythonKnowledgeResponse knowledge,
                              AnswerResponse.Provenance provenance, long retrievalMs) {
            this(request, prompt, knowledge, provenance, retrievalMs, List.of());
        }
    }
}
