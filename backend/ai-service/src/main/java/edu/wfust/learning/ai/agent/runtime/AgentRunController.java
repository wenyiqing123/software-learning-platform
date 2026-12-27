package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.agent.TutorAgentOrchestrator;
import edu.wfust.learning.ai.agent.TutorAgentOrchestrator.PreparedResume;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher.Permit;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.ResumeRequest;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunCheckpointsResponse;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerReceipt;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerRequest;
import edu.wfust.learning.ai.agent.runtime.DistributedSessionLeaseManager.LeaseHandle;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Agent 运行时治理接口：
 * <ul>
 *     <li>{@code POST /api/ai/runs/{runId}/steer}：运行中用户中途追加、转向或安全暂停；</li>
 *     <li>{@code GET /api/ai/runs/{runId}/checkpoints}：查询本学生指定运行任务的步级快照列表；</li>
 *     <li>{@code POST /api/ai/runs/{runId}/resume}：同步完成归属与并发锁抢占后以 SSE 流式断点续跑。</li>
 * </ul>
 * 严格双重校验 {@code ROLE_STUDENT} 与 {@code run.studentId == currentUserId}（匿名 401、管理员/跨生 403、缺失 404、冲突 409）。
 */
@RestController
@RequestMapping("/api/ai/runs")
@PreAuthorize("hasRole('STUDENT')")
@Validated
public class AgentRunController {
    private final MidRunSteeringCoordinator steeringCoordinator;
    private final AgentRunCheckpointStore checkpointStore;
    private final TutorAgentOrchestrator orchestrator;
    private final DistributedSessionLeaseManager leaseManager;
    private final AgentBulkheadDispatcher bulkheadDispatcher;
    private final ScheduledExecutorService deadlines;
    private volatile Duration streamTimeout = Duration.ofSeconds(120);

    @Autowired(required = false)
    void setStreamTimeout(@Value("${ai.stream.timeout:120s}") Duration streamTimeout) {
        if (streamTimeout != null && streamTimeout.toSeconds() >= 10 && streamTimeout.compareTo(Duration.ofMinutes(10)) <= 0) {
            this.streamTimeout = streamTimeout;
        }
    }

    public AgentRunController(
            MidRunSteeringCoordinator steeringCoordinator,
            AgentRunCheckpointStore checkpointStore,
            TutorAgentOrchestrator orchestrator,
            @Autowired(required = false) DistributedSessionLeaseManager leaseManager,
            @Autowired(required = false) AgentBulkheadDispatcher bulkheadDispatcher,
            @Autowired(required = false) @Qualifier("aiStreamDeadlines") ScheduledExecutorService deadlines
    ) {
        this.steeringCoordinator = steeringCoordinator;
        this.checkpointStore = checkpointStore;
        this.orchestrator = orchestrator;
        this.leaseManager = leaseManager;
        this.bulkheadDispatcher = bulkheadDispatcher;
        this.deadlines = deadlines;
    }

    @PostMapping("/{runId}/steer")
    public SteerReceipt steerRun(
            Authentication authentication,
            @PathVariable String runId,
            @Valid @RequestBody SteerRequest request
    ) {
        String studentId = requireStudentId(authentication);
        if (steeringCoordinator == null) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "STEERING_UNAVAILABLE", "运行中控制服务暂不可用。", false);
        }
        return steeringCoordinator.submitSteer(runId, studentId, request);
    }

    @GetMapping("/{runId}/checkpoints")
    public RunCheckpointsResponse getCheckpoints(
            Authentication authentication,
            @PathVariable String runId
    ) {
        String studentId = requireStudentId(authentication);
        String validRunId = requireValidRunId(runId);
        if (checkpointStore == null) {
            throw new AiFailure(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "未找到对应的执行快照。", true);
        }
        RunMetadataEnvelope meta = checkpointStore.loadRunMetadata(validRunId)
                .orElseThrow(() -> new AiFailure(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "未找到对应的智能体执行任务。", true));
        if (!Objects.equals(meta.studentId(), studentId)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权查看其他学生的智能体运行快照。", true);
        }
        List<CheckpointSummary> summaries = checkpointStore.listCheckpointSummaries(validRunId);
        return new RunCheckpointsResponse(
                meta.runId(),
                meta.sessionId(),
                meta.latestState(),
                meta.stopReason(),
                meta.resumable(),
                summaries
        );
    }

    @PostMapping(value = "/{runId}/resume", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter resumeRun(
            Authentication authentication,
            @PathVariable String runId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody(required = false) ResumeRequest request,
            HttpServletResponse response
    ) {
        String studentId = requireStudentId(authentication);
        String validRunId = requireValidRunId(runId);
        if (orchestrator == null) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "AGENT_ORCHESTRATOR_UNAVAILABLE", "助教编排器暂不可用。", false);
        }

        // 在返回 SseEmitter 之前同步完成所有权限、可续跑状态、并发锁与四域舱壁许可抢占
        PreparedResume prepared = orchestrator.prepareResume(validRunId, studentId, request);
        LeaseHandle userQuotaSlot = null;
        Permit bulkheadPermit = null;
        try {
            if (leaseManager != null) {
                userQuotaSlot = leaseManager.acquireUserQuotaSlot(studentId, validRunId);
            }
            if (bulkheadDispatcher != null) {
                bulkheadPermit = bulkheadDispatcher.acquire(BulkheadDomain.INTERACTIVE_QA);
            }
        } catch (RuntimeException ex) {
            safeRelease(bulkheadPermit);
            safeCloseLease(userQuotaSlot);
            orchestrator.releasePreparedResume(prepared);
            throw ex;
        }

        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
        }
        Duration timeoutBudget = streamTimeout.compareTo(Duration.ofSeconds(10)) > 0
                ? streamTimeout.minusSeconds(5)
                : Duration.ofSeconds(5);
        SseEmitter emitter = new SseEmitter(timeoutBudget.toMillis() + 5_000L);
        String traceId = MDC.get(TraceHeaders.MDC_KEY);
        LeaseHandle finalUserSlot = userQuotaSlot;
        Permit finalPermit = bulkheadPermit;
        AtomicBoolean released = new AtomicBoolean(false);
        Runnable releaseAll = () -> {
            if (released.compareAndSet(false, true)) {
                safeRelease(finalPermit);
                safeCloseLease(finalUserSlot);
                orchestrator.releasePreparedResume(prepared);
            }
        };

        try {
            ResumeSseSession session = new ResumeSseSession(
                    orchestrator, prepared, studentId, authorization, traceId, timeoutBudget,
                    emitter, deadlines, releaseAll);
            session.start();
            return emitter;
        } catch (RuntimeException ex) {
            releaseAll.run();
            throw ex;
        }
    }

    private static String requireValidRunId(String runId) {
        if (runId == null || !AgentRunModels.SAFE_RUN_ID_PATTERN.matcher(runId.trim()).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "runId 格式无效。", true);
        }
        return runId.trim();
    }

    private static String requireStudentId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "未获取到当前登录学生身份。", true);
        }
        return authentication.getName().trim();
    }

    private static void safeRelease(Permit permit) {
        if (permit != null) {
            try {
                permit.release();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static void safeCloseLease(LeaseHandle handle) {
        if (handle != null) {
            try {
                handle.release();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private static final class ResumeSseSession {
        private final TutorAgentOrchestrator orchestrator;
        private final PreparedResume prepared;
        private final String studentId;
        private final String authorization;
        private final String traceId;
        private final Duration timeoutBudget;
        private final SseEmitter emitter;
        private final ScheduledExecutorService deadlines;
    private volatile Duration streamTimeout = Duration.ofSeconds(120);

    @Autowired(required = false)
    void setStreamTimeout(@Value("${ai.stream.timeout:120s}") Duration streamTimeout) {
        if (streamTimeout != null && streamTimeout.toSeconds() >= 10 && streamTimeout.compareTo(Duration.ofMinutes(10)) <= 0) {
            this.streamTimeout = streamTimeout;
        }
    }
        private final Runnable releaseAll;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Disposable disposable;
        private volatile ScheduledFuture<?> deadlineFuture;
        private volatile boolean terminal;

        private ResumeSseSession(
                TutorAgentOrchestrator orchestrator,
                PreparedResume prepared,
                String studentId,
                String authorization,
                String traceId,
                Duration timeoutBudget,
                SseEmitter emitter,
                ScheduledExecutorService deadlines,
                Runnable releaseAll
        ) {
            this.orchestrator = orchestrator;
            this.prepared = prepared;
            this.studentId = studentId;
            this.authorization = authorization;
            this.traceId = traceId;
            this.timeoutBudget = timeoutBudget;
            this.emitter = emitter;
            this.deadlines = deadlines;
            this.releaseAll = releaseAll;
        }

        void start() {
            lock.lock();
            try {
                emitter.onCompletion(this::cancel);
                emitter.onError(err -> cancel());
                emitter.onTimeout(this::timeout);
                if (deadlines != null) {
                    deadlineFuture = deadlines.schedule(this::timeout, timeoutBudget.toMillis(), TimeUnit.MILLISECONDS);
                }
            } finally {
                lock.unlock();
            }
            if (!send("status", Map.of("stage", "generating", "resumingRunId", prepared.metadata().runId()))) {
                return;
            }
            Disposable started = orchestrator.startResumeStream(
                    prepared,
                    studentId,
                    authorization,
                    traceId,
                    timeoutBudget,
                    this::sendTrace,
                    chunk -> send("delta", Map.of("content", chunk)),
                    this::complete,
                    this::fail
            );
            boolean shouldDispose = false;
            lock.lock();
            try {
                if (terminal) {
                    shouldDispose = true;
                } else {
                    this.disposable = started;
                }
            } finally {
                lock.unlock();
            }
            if (shouldDispose && started != null) {
                started.dispose();
            }
        }

        private void sendTrace(String eventName, Map<String, Object> payload) {
            lock.lock();
            try {
                if (!terminal && eventName != null && payload != null) {
                    send(eventName, payload);
                }
            } finally {
                lock.unlock();
            }
        }

        private void complete(AnswerResponse response) {
            lock.lock();
            try {
                if (terminal) {
                    return;
                }
                if (send("done", response)) {
                    terminal = true;
                    cleanup(false);
                    emitter.complete();
                }
            } finally {
                lock.unlock();
            }
        }

        private void fail(Throwable err) {
            lock.lock();
            try {
                if (terminal) {
                    return;
                }
                AiFailure failure = err instanceof AiFailure known ? known : AiFailure.model(err);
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
                cleanup(false);
                emitter.complete();
            } finally {
                lock.unlock();
            }
        }

        private void timeout() {
            lock.lock();
            try {
                if (terminal) {
                    return;
                }
                if (disposable != null) {
                    disposable.dispose();
                }
                fail(new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "RESUME_TIMEOUT", "断点续跑请求超时，请稍后重试。", true));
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

        private boolean send(String name, Object payload) {
            lock.lock();
            try {
                if (terminal) {
                    return false;
                }
                try {
                    emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
                    return true;
                } catch (IOException | IllegalStateException ex) {
                    terminal = true;
                    cleanup(true);
                    return false;
                }
            } finally {
                lock.unlock();
            }
        }

        private void cleanup(boolean cancelWork) {
            if (deadlineFuture != null) {
                deadlineFuture.cancel(false);
            }
            if (cancelWork && disposable != null) {
                disposable.dispose();
            }
            releaseAll.run();
        }
    }
}
