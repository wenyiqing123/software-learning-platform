package edu.wfust.learning.ai;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.Disposables;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/** Owns every resource for one SSE response, including cancellation during prepare/subscribe races. */
final class AnswerStreamSession {
    private final AnswerService service;
    private final AnswerRequest request;
    private final SseEmitter emitter;
    private final ExecutorService workers;
    private final ScheduledExecutorService deadlines;
    private final Duration timeout;
    private final Disposable.Swap subscription = Disposables.swap();
    private final FutureTask<Void> work;
    private final String traceId;
    private final Runnable onRelease;
    private final AtomicBoolean released = new AtomicBoolean(false);
    private final ReentrantLock lock = new ReentrantLock();
    private final String userId;
    private final String authorizationHeader;
    private final long startedAt = System.nanoTime();
    private final StringBuilder answer = new StringBuilder();
    private ScheduledFuture<?> deadline;
    private volatile Thread workerThread;
    private boolean terminal;
    private boolean generatingNotified;
    private boolean usingAgentScope;
    private boolean knowledgeEventSent;
    private boolean anyDeltaEmitted;
    private edu.wfust.learning.ai.client.PythonKnowledgeResponse probedKnowledge;
    private long probedRetrievalMs;
    private String fallbackReason;
    private volatile Future<?> fallbackWork;
    private AnswerService.PreparedAnswer prepared;
    private long generationStartedAt;
    private AnswerResponse.TokenUsage usage;

    AnswerStreamSession(AnswerService service, AnswerRequest request, SseEmitter emitter,
                        ExecutorService workers, ScheduledExecutorService deadlines, Duration timeout) {
        this(service, request, emitter, workers, deadlines, timeout, () -> { }, null, null);
    }

    AnswerStreamSession(AnswerService service, AnswerRequest request, SseEmitter emitter,
                        ExecutorService workers, ScheduledExecutorService deadlines, Duration timeout,
                        Runnable onRelease) {
        this(service, request, emitter, workers, deadlines, timeout, onRelease, null, null);
    }

    AnswerStreamSession(AnswerService service, AnswerRequest request, SseEmitter emitter,
                        ExecutorService workers, ScheduledExecutorService deadlines, Duration timeout,
                        Runnable onRelease, String userId, String authorizationHeader) {
        this.service = service;
        this.request = request;
        this.emitter = emitter;
        this.workers = workers;
        this.deadlines = deadlines;
        this.timeout = timeout;
        this.traceId = org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        this.onRelease = onRelease == null ? () -> { } : onRelease;
        this.userId = userId;
        this.authorizationHeader = authorizationHeader;
        this.work = new FutureTask<>(() -> { runWithTraceMdc(this::run); return null; });
    }

    void start() {
        lock.lock();
        try {
            emitter.onCompletion(this::cancel);
            emitter.onError(error -> cancel());
            emitter.onTimeout(() -> runWithTraceMdc(this::timeout));
            try {
                deadline = deadlines.schedule(() -> runWithTraceMdc(this::timeout), timeout.toMillis(), TimeUnit.MILLISECONDS);
                workers.execute(work);
            } catch (RejectedExecutionException rejected) {
                terminal = true;
                cleanup(true);
                throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY", "AI 服务繁忙，请稍后重试。", true);
            }
        } finally {
            lock.unlock();
        }
    }

    /** 在异步流工作线程与超时回调线程中透传并还原 MDC 链路追踪标识。 */
    private void runWithTraceMdc(Runnable action) {
        String previous = org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, traceId);
        } else {
            org.slf4j.MDC.remove(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        }
        try {
            action.run();
        } finally {
            if (previous == null || previous.isBlank()) {
                org.slf4j.MDC.remove(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
            } else {
                org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, previous);
            }
        }
    }

    private void run() {
        workerThread = Thread.currentThread();
        if (tryServeSemanticCacheFastPath()) {
            return;
        }
        if (service.shouldUseAgentScope(request)) {
            usingAgentScope = true;
            runAgentScopeStream();
            return;
        }
        boolean skipLookupStage = request.mode() == QaMode.DIRECT
                || (request.hasAttachments() && request.question().isBlank());
        if (!send("status", Map.of("stage", skipLookupStage ? "generating" : "retrieving"))) return;
        try {
            AnswerService.PreparedAnswer result = service.prepare(request);
            boolean abortPrepare = false;
            lock.lock();
            try {
                if (terminal) {
                    abortPrepare = true;
                } else {
                    prepared = result;
                    var evidence = prepared.knowledge();
                    boolean matched = evidence != null && evidence.hasEvidence() && !evidence.triples().isEmpty();
                    if (!send("knowledge", Map.of("entities", evidence == null ? List.of() : evidence.entities(),
                            "triples", evidence == null ? List.of() : evidence.triples(),
                            "hasEvidence", evidence != null && evidence.hasEvidence(),
                            "knowledgeMatched", matched,
                            "provenance", prepared.provenance()))) {
                        abortPrepare = true;
                    } else {
                        generationStartedAt = System.nanoTime();
                    }
                }
            } finally {
                lock.unlock();
            }
            if (abortPrepare) return;
            if (service.isInteractiveZeroEvidence(result)) {
                AnswerResponse zeroResponse = service.zeroEvidenceResponse(result);
                lock.lock();
                try {
                    if (terminal) return;
                    if (!send("delta", Map.of("content", zeroResponse.answer()))) return;
                    if (!send("done", zeroResponse)) return;
                    terminal = true;
                    cleanup(false);
                    emitter.complete();
                } finally {
                    lock.unlock();
                }
                return;
            }
            if (service.usesDedicatedRankedModel(result)) {
                AnswerResponse validated = service.executePrepared(result);
                lock.lock();
                try {
                    if (terminal) return;
                    if ("KNOWLEDGE_INSUFFICIENT".equals(validated.errorCode())
                            || "KNOWLEDGE_CONFLICT".equals(validated.errorCode())) {
                        String fallback = validated.error() != null && !validated.error().isBlank()
                                ? validated.error()
                                : "当前课程图谱检索证据不足，无法可靠回答该问题，请结合教材原文核对。";
                        AnswerResponse honest = new AnswerResponse(validated.question(), validated.mode(), fallback,
                                validated.entities(), validated.triples(), validated.hasEvidence(),
                                validated.latencyMs(), validated.prompt(), null, validated.provenance(),
                                validated.timings(), validated.usage(), null, validated.grounding(),
                                validated.experimentType(), validated.modelVariant(), validated.resultKey(),
                                validated.knowledgeMatched());
                        if (!send("delta", Map.of("content", fallback))) return;
                        if (!send("done", honest)) return;
                        terminal = true;
                        cleanup(false);
                        emitter.complete();
                        return;
                    }
                    if (validated.errorCode() != null || validated.answer().isBlank()) {
                        fail(new AiFailure(HttpStatus.SERVICE_UNAVAILABLE,
                                validated.errorCode() == null ? "ANSWER_EVIDENCE_MISMATCH" : validated.errorCode(),
                                validated.error() == null ? "模型回答未通过证据校验。" : validated.error(), true));
                        return;
                    }
                    if (!send("delta", Map.of("content", validated.answer()))) return;
                    if (!send("done", validated)) return;
                    terminal = true;
                    cleanup(false);
                    emitter.complete();
                } finally {
                    lock.unlock();
                }
                return;
            }
            // Swap is disposed before a late subscribe() return can install a live subscription.
            subscription.update(service.stream(result).subscribe(this::next, this::fail, this::complete));
        } catch (RuntimeException exception) { fail(exception); }
    }

    private void next(ChatResponse response) {
        lock.lock();
        try {
            if (terminal) return;
            AnswerResponse.TokenUsage chunkUsage = AnswerResponse.TokenUsage.from(response);
            if (chunkUsage != null) usage = chunkUsage;
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) return;
            String text = response.getResult().getOutput().getText();
            if (text != null && !text.isEmpty()) {
                if (usingAgentScope && !generatingNotified) {
                    generatingNotified = true;
                    if (!send("status", Map.of("stage", "generating"))) return;
                }
                anyDeltaEmitted = true;
                answer.append(text);
                send("delta", Map.of("content", text));
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * SSE 主通道语义缓存快路径（MeanCache arXiv:2403.02694）：
     * 命中无个性化客观单轮概念问答时，跳过图谱检索与 LLM 生成直接下发 status/knowledge/delta/done。
     */
    private boolean tryServeSemanticCacheFastPath() {
        if (!service.isSemanticCacheable(request)) {
            return false;
        }
        try {
            service.requireInteractive(request);
            var cachedOpt = service.lookupSemanticCache(request);
            if (cachedOpt.isEmpty()) {
                return false;
            }
            AnswerResponse cached = cachedOpt.get();
            lock.lock();
            try {
                if (terminal) {
                    return true;
                }
                if (!send("status", Map.of("stage", "generating"))) return true;
                Map<String, Object> knowledgePayload = new java.util.LinkedHashMap<>();
                knowledgePayload.put("entities", cached.entities());
                knowledgePayload.put("triples", cached.triples());
                knowledgePayload.put("hasEvidence", cached.hasEvidence());
                knowledgePayload.put("knowledgeMatched", Boolean.TRUE.equals(cached.knowledgeMatched()));
                if (cached.provenance() != null) {
                    knowledgePayload.put("provenance", cached.provenance());
                }
                if (!send("knowledge", knowledgePayload)) return true;
                if (!send("delta", Map.of("content", cached.answer()))) return true;
                if (!send("done", cached)) return true;
                terminal = true;
                cleanup(false);
                emitter.complete();
                return true;
            } finally {
                lock.unlock();
            }
        } catch (RuntimeException ex) {
            fail(ex);
            return true;
        }
    }

    private void complete() {
        lock.lock();
        try {
            if (terminal) return;
            if (answer.toString().isBlank()) {
                fail(AiFailure.modelEmpty());
                return;
            }
            long totalMs = AnswerService.elapsedMs(startedAt);
            long genMs = AnswerService.elapsedMs(generationStartedAt);
            AnswerResponse result = usingAgentScope
                    ? service.completedToollessFallback(prepared, userId, answer.toString(), totalMs, genMs,
                            usage, fallbackReason, this::sendAgentTraceEvent)
                    : service.completed(prepared, answer.toString(), totalMs, genMs, usage);
            if (!usingAgentScope) {
                service.storeSemanticCache(request, result);
            }
            if (!send("done", result)) return;
            terminal = true;
            cleanup(false);
            emitter.complete();
        } finally {
            lock.unlock();
        }
    }

    private void runAgentScopeStream() {
        if (!send("status", Map.of("stage", "orchestrating"))) return;
        try {
            service.requireInteractive(request);
            edu.wfust.learning.ai.client.PythonKnowledgeResponse initial = service.probeAgentKnowledge(request);
            long retrievalMs = AnswerService.elapsedMs(startedAt);
            probedKnowledge = initial;
            probedRetrievalMs = retrievalMs;
            if (!service.shouldAttemptAgentScope(request)) {
                runToollessFallbackStream("当前本地模型不支持工具调用，已自动切换为知识与附件直答模式。");
                return;
            }
            if (!send("knowledge", edu.wfust.learning.ai.agent.TutorAgentOrchestrator.buildKnowledgeEventPayload(initial, null))) {
                return;
            }
            knowledgeEventSent = true;
            generationStartedAt = System.nanoTime();
            subscription.update(service.streamWithAgentScope(
                    request,
                    userId,
                    authorizationHeader,
                    initial,
                    startedAt,
                    retrievalMs,
                    timeout,
                    this::sendAgentTraceEvent,
                    this::nextAgentDelta,
                    this::completeAgentResponse,
                    this::handleAgentScopeError
            ));
        } catch (RuntimeException exception) {
            handleAgentScopeError(exception);
        }
    }

    private void handleAgentScopeError(Throwable exception) {
        String reason = null;
        lock.lock();
        try {
            if (terminal) return;
            if (!anyDeltaEmitted && service.isToollessFallbackEnabled()
                    && AiFailure.isToolCallingUnsupported(exception)) {
                service.markEndpointToolUnsupported();
                reason = "检测到当前模型端点不支持工具调用，已自动切换为知识与附件直答模式。";
            }
        } finally {
            lock.unlock();
        }
        if (reason == null) {
            fail(exception);
            return;
        }
        final String resolvedReason = reason;
        if (Thread.currentThread() == workerThread) {
            runToollessFallbackStream(resolvedReason);
            return;
        }
        try {
            fallbackWork = workers.submit(() -> runWithTraceMdc(() -> {
                workerThread = Thread.currentThread();
                runToollessFallbackStream(resolvedReason);
            }));
        } catch (RejectedExecutionException rejected) {
            fail(exception);
        }
    }

    private void runToollessFallbackStream(String reason) {
        lock.lock();
        try {
            if (terminal) return;
            fallbackReason = reason;
        } finally {
            lock.unlock();
        }
        emitToollessFallbackStep(reason);
        try {
            AnswerService.PreparedAnswer result = service.prepareToollessFallback(
                    request, probedKnowledge, probedRetrievalMs);
            boolean abort = false;
            lock.lock();
            try {
                if (terminal) {
                    abort = true;
                } else {
                    prepared = result;
                    if (!knowledgeEventSent) {
                        var evidence = prepared.knowledge();
                        boolean matched = evidence != null && evidence.hasEvidence() && !evidence.triples().isEmpty();
                        if (!send("knowledge", Map.of(
                                "entities", evidence == null ? List.of() : evidence.entities(),
                                "triples", evidence == null ? List.of() : evidence.triples(),
                                "hasEvidence", evidence != null && evidence.hasEvidence(),
                                "knowledgeMatched", matched,
                                "provenance", prepared.provenance()))) {
                            abort = true;
                        } else {
                            knowledgeEventSent = true;
                        }
                    }
                    if (!abort) {
                        generationStartedAt = System.nanoTime();
                    }
                }
            } finally {
                lock.unlock();
            }
            if (abort) return;
            if (service.isInteractiveZeroEvidence(result)) {
                AnswerResponse zeroResponse = service.sanitizeFallbackResponse(
                        service.zeroEvidenceResponse(result), result, reason);
                lock.lock();
                try {
                    if (terminal) return;
                    if (!generatingNotified) {
                        generatingNotified = true;
                        if (!send("status", Map.of("stage", "generating"))) return;
                    }
                    if (!send("delta", Map.of("content", zeroResponse.answer()))) return;
                    if (!send("done", zeroResponse)) return;
                    terminal = true;
                    cleanup(false);
                    emitter.complete();
                } finally {
                    lock.unlock();
                }
                return;
            }
            if (service.usesDedicatedRankedModel(result)) {
                AnswerResponse validated = service.executePrepared(result);
                lock.lock();
                try {
                    if (terminal) return;
                    if ("KNOWLEDGE_INSUFFICIENT".equals(validated.errorCode())
                            || "KNOWLEDGE_CONFLICT".equals(validated.errorCode())) {
                        String fallback = validated.error() != null && !validated.error().isBlank()
                                ? validated.error()
                                : "当前课程图谱检索证据不足，无法可靠回答该问题，请结合教材原文核对。";
                        AnswerResponse honest = new AnswerResponse(validated.question(), validated.mode(), fallback,
                                validated.entities(), validated.triples(), validated.hasEvidence(),
                                validated.latencyMs(), validated.prompt(), null, validated.provenance(),
                                validated.timings(), validated.usage(), null, validated.grounding(),
                                validated.experimentType(), validated.modelVariant(), validated.resultKey(),
                                validated.knowledgeMatched());
                        AnswerResponse sanitized = service.sanitizeFallbackResponse(honest, result, reason);
                        if (!generatingNotified) {
                            generatingNotified = true;
                            if (!send("status", Map.of("stage", "generating"))) return;
                        }
                        if (!send("delta", Map.of("content", sanitized.answer()))) return;
                        if (!send("done", sanitized)) return;
                        terminal = true;
                        cleanup(false);
                        emitter.complete();
                        return;
                    }
                    if (validated.errorCode() != null || validated.answer().isBlank()) {
                        fail(new AiFailure(HttpStatus.SERVICE_UNAVAILABLE,
                                validated.errorCode() == null ? "ANSWER_EVIDENCE_MISMATCH" : validated.errorCode(),
                                validated.error() == null ? "模型回答未通过证据校验。" : validated.error(), true));
                        return;
                    }
                    AnswerResponse sanitized = service.sanitizeFallbackResponse(validated, result, reason);
                    if (!generatingNotified) {
                        generatingNotified = true;
                        if (!send("status", Map.of("stage", "generating"))) return;
                    }
                    if (!send("delta", Map.of("content", sanitized.answer()))) return;
                    if (!send("done", sanitized)) return;
                    terminal = true;
                    cleanup(false);
                    emitter.complete();
                } finally {
                    lock.unlock();
                }
                return;
            }
            subscription.update(service.streamToollessFallback(result).subscribe(this::next, this::fail, this::complete));
        } catch (RuntimeException exception) {
            fail(exception);
        }
    }

    private void emitToollessFallbackStep(String summary) {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("stepId", "fallback-toolless");
        payload.put("kind", "agent");
        payload.put("agentName", "TutorFallback");
        payload.put("phase", "completed");
        payload.put("status", "degraded");
        payload.put("summary", summary);
        payload.put("durationMs", 0L);
        sendAgentTraceEvent("agent_step", payload);
    }

    private void sendAgentTraceEvent(String eventName, Map<String, Object> payload) {
        lock.lock();
        try {
            if (terminal || eventName == null || payload == null) return;
            send(eventName, payload);
        } finally {
            lock.unlock();
        }
    }

    private void nextAgentDelta(String chunk) {
        lock.lock();
        try {
            if (terminal || chunk == null || chunk.isEmpty()) return;
            if (!generatingNotified) {
                generatingNotified = true;
                if (!send("status", Map.of("stage", "generating"))) return;
            }
            anyDeltaEmitted = true;
            answer.append(chunk);
            send("delta", Map.of("content", chunk));
        } finally {
            lock.unlock();
        }
    }

    private void completeAgentResponse(AnswerResponse result) {
        lock.lock();
        try {
            if (terminal) return;
            if (result == null || result.answer() == null || result.answer().isBlank()) {
                fail(AiFailure.modelEmpty());
                return;
            }
            service.storeSemanticCache(request, result);
            if (!send("done", result)) return;
            terminal = true;
            cleanup(false);
            emitter.complete();
        } finally {
            lock.unlock();
        }
    }

    private void fail(Throwable exception) {
        lock.lock();
        try {
            if (terminal) return;
            AiFailure failure;
            if (exception instanceof AiFailure known) {
                failure = known;
            } else if (AiFailure.hasCauseType(exception,
                    edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException.class)
                    || (!usingAgentScope && prepared == null && request.mode() != QaMode.DIRECT)) {
                failure = AiFailure.knowledge(exception);
            } else {
                failure = AiFailure.model(exception);
            }
            java.util.Map<String, Object> errorPayload = new java.util.LinkedHashMap<>();
            errorPayload.put("code", failure.code());
            errorPayload.put("message", failure.getMessage());
            errorPayload.put("configured", failure.configured());
            if (traceId != null && !traceId.isBlank()) {
                errorPayload.put("traceId", traceId);
            }
            if (!send("error", errorPayload)) return;
            terminal = true;
            cleanup(true);
            emitter.complete();
        } finally {
            lock.unlock();
        }
    }

    private void timeout() {
        fail(new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "STREAM_TIMEOUT", "AI 流式请求超时，请稍后重试。", true));
    }

    private boolean send(String name, Object payload) {
        lock.lock();
        try {
            if (terminal) return false;
            try {
                emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
                return true;
            } catch (IOException | IllegalStateException disconnected) {
                terminal = true;
                cleanup(true);
                // Spring dispatches send IOExceptions to its error lifecycle; no second completion or event is sent.
                return false;
            }
        } finally {
            lock.unlock();
        }
    }

    private void cancel() {
        lock.lock();
        try {
            if (terminal) return;
            terminal = true;
            cleanup(true);
        } finally {
            lock.unlock();
        }
    }

    private void cleanup(boolean cancelWork) {
        subscription.dispose();
        if (deadline != null) deadline.cancel(false);
        if (cancelWork) {
            boolean interrupt = Thread.currentThread() != workerThread;
            work.cancel(interrupt);
            Future<?> extra = fallbackWork;
            if (extra != null) extra.cancel(interrupt);
        }
        if (released.compareAndSet(false, true)) {
            onRelease.run();
        }
    }
}
