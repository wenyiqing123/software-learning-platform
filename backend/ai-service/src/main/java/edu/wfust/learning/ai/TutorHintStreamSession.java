package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.Disposables;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 管理单次分步提示（POST /api/ai/tutor/hint/stream）的 SSE 生命周期、取消与超时回收。
 * L1/L2 与无证据场景即时推送模板分块，L3 真实流式转发模型 token 增量。
 */
final class TutorHintStreamSession {
    private final TutorHintService service;
    private final TutorHintRequest request;
    private final SseEmitter emitter;
    private final ExecutorService workers;
    private final ScheduledExecutorService deadlines;
    private final Duration timeout;
    private final Disposable.Swap subscription = Disposables.swap();
    private final FutureTask<Void> work;
    private final String traceId;
    private final ReentrantLock lock = new ReentrantLock();
    private final StringBuilder assembled = new StringBuilder();
    private TutorHintService.PreparedHint prepared;
    private ScheduledFuture<?> deadline;
    private volatile Thread workerThread;
    private boolean terminal;

    TutorHintStreamSession(
            TutorHintService service,
            TutorHintRequest request,
            SseEmitter emitter,
            ExecutorService workers,
            ScheduledExecutorService deadlines,
            Duration timeout
    ) {
        this.service = service;
        this.request = request;
        this.emitter = emitter;
        this.workers = workers;
        this.deadlines = deadlines;
        this.timeout = timeout;
        this.traceId = MDC.get(TraceHeaders.MDC_KEY);
        this.work = new FutureTask<>(() -> {
            runWithTraceMdc(this::run);
            return null;
        });
    }

    void start() {
        lock.lock();
        try {
            emitter.onCompletion(this::cancel);
            emitter.onError(err -> cancel());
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

    private void runWithTraceMdc(Runnable action) {
        String previous = MDC.get(TraceHeaders.MDC_KEY);
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId);
        } else {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
        try {
            action.run();
        } finally {
            if (previous == null || previous.isBlank()) {
                MDC.remove(TraceHeaders.MDC_KEY);
            } else {
                MDC.put(TraceHeaders.MDC_KEY, previous);
            }
        }
    }

    private void run() {
        workerThread = Thread.currentThread();
        if (!send("status", Map.of("stage", "retrieving", "level", request.level()))) {
            return;
        }
        try {
            TutorHintService.PreparedHint result = service.prepareHint(request);
            boolean abort = false;
            lock.lock();
            try {
                if (terminal) {
                    abort = true;
                } else {
                    prepared = result;
                    Map<String, Object> evidencePayload = new LinkedHashMap<>();
                    evidencePayload.put("level", result.level());
                    evidencePayload.put("hasEvidence", result.hasEvidence());
                    evidencePayload.put("evidence", result.evidence());
                    if (!send("evidence", evidencePayload)) {
                        abort = true;
                    }
                }
            } finally {
                lock.unlock();
            }
            if (abort) {
                return;
            }
            if (result.staticContent() != null) {
                emitStaticAndComplete(result);
                return;
            }
            if (!send("status", Map.of("stage", "generating", "level", result.level()))) {
                return;
            }
            subscription.update(service.streamLevelThree(result)
                    .subscribe(this::nextDelta, this::fail, this::complete));
        } catch (RuntimeException exception) {
            fail(exception);
        }
    }

    private void emitStaticAndComplete(TutorHintService.PreparedHint result) {
        lock.lock();
        try {
            if (terminal) {
                return;
            }
            if (!send("delta", Map.of("content", result.staticContent()))) {
                return;
            }
            if (!send("done", result.toResponse(result.staticContent()))) {
                return;
            }
            terminal = true;
            cleanup(false);
            emitter.complete();
        } finally {
            lock.unlock();
        }
    }

    private void nextDelta(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return;
        }
        lock.lock();
        try {
            if (terminal) {
                return;
            }
            assembled.append(chunk);
            send("delta", Map.of("content", chunk));
        } finally {
            lock.unlock();
        }
    }

    private void complete() {
        lock.lock();
        try {
            if (terminal) {
                return;
            }
            String content = assembled.toString();
            if (content.isBlank() || prepared == null) {
                fail(AiFailure.modelEmpty());
                return;
            }
            if (!send("done", prepared.toResponse(content))) {
                return;
            }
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
            if (terminal) {
                return;
            }
            AiFailure failure;
            if (exception instanceof AiFailure known) {
                failure = known;
            } else if (AiFailure.hasCauseType(exception, KnowledgeServiceUnavailableException.class)
                    || prepared == null) {
                failure = AiFailure.knowledge(exception);
            } else {
                failure = AiFailure.model(exception);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("code", failure.code());
            payload.put("message", failure.getMessage());
            payload.put("configured", failure.configured());
            if (traceId != null && !traceId.isBlank()) {
                payload.put("traceId", traceId);
            }
            if (!send("error", payload)) {
                return;
            }
            terminal = true;
            cleanup(true);
            emitter.complete();
        } finally {
            lock.unlock();
        }
    }

    private void timeout() {
        fail(new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "STREAM_TIMEOUT", "分步提示生成超时，请稍后重试。", true));
    }

    private boolean send(String name, Object payload) {
        lock.lock();
        try {
            if (terminal) {
                return false;
            }
            try {
                emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
                return true;
            } catch (IOException | IllegalStateException disconnected) {
                terminal = true;
                cleanup(true);
                return false;
            }
        } finally {
            lock.unlock();
        }
    }

    private void cancel() {
        lock.lock();
        try {
            if (terminal) {
                return;
            }
            terminal = true;
            cleanup(true);
        } finally {
            lock.unlock();
        }
    }

    private void cleanup(boolean cancelWork) {
        subscription.dispose();
        if (deadline != null) {
            deadline.cancel(false);
        }
        if (cancelWork) {
            boolean interrupt = Thread.currentThread() != workerThread;
            work.cancel(interrupt);
        }
    }
}
