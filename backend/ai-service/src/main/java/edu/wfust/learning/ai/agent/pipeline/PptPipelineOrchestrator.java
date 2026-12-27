package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher.Permit;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.ai.agent.pipeline.AgentSequentialPipeline.StageDefinition;
import edu.wfust.learning.ai.agent.pipeline.CourseSyllabusPlannerService.CourseConfigHint;
import edu.wfust.learning.ai.agent.pipeline.CourseSyllabusPlannerService.PlanResult;
import edu.wfust.learning.ai.agent.pipeline.Iter2TripleExtractionService.ExtractionResult;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ChapterDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.CommitDraftRequest;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.CourseDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ExtractedTripleDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.FailedTripleItem;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ParsedPptxResponse;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineCommitOutcome;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineReviewDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineStats;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptJobStatus;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJob;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobSummary;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobView;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.QuestionDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.SlidePayload;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.locks.ReentrantLock;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 管理端 PPT 智能建课流水线编排核心服务：
 * - 上传接收（同步 202 返回任务摘要 + 异步后台解析/并行抽取规划）；
 * - SSE 实时进度推流（15s 心跳保活，终态自动闭合）；
 * - 管理员可视化审校确认后，经分布式锁防重调用 learning-service 受控建课与写图（仅限 Space 3）。
 */
@Service
public class PptPipelineOrchestrator implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(PptPipelineOrchestrator.class);
    private static final int CONTROLLED_SPACE_ID = 3;
    private static final long SSE_HEARTBEAT_SECONDS = 15L;
    private static final int MAX_SLIDE_PREVIEW_CHARS = 800;

    public record StartJobRequest(
            String filename,
            byte[] fileBytes,
            Path tempFilePath,
            String subjectName,
            String mode,
            Long existingCourseId,
            int targetSpaceId,
            String courseCode,
            String courseTitle,
            String term,
            String description,
            String versionName
    ) {
        public StartJobRequest(
                String filename,
                byte[] fileBytes,
                String subjectName,
                String mode,
                Long existingCourseId,
                int targetSpaceId,
                String courseCode,
                String courseTitle,
                String term,
                String description,
                String versionName
        ) {
            this(filename, fileBytes, null, subjectName, mode, existingCourseId, targetSpaceId,
                    courseCode, courseTitle, term, description, versionName);
        }
    }

    public record ExportedTriplesFile(
            String filename,
            String contentType,
            byte[] content
    ) { }

    private static final class PipelineExecutionContext {
        final String jobId;
        final String adminUserId;
        final String traceId;
        final String sourceFilename;
        final String subjectName;
        final CourseConfigHint hint;
        final long startedNanos;
        volatile byte[] fileBytes;
        volatile Path tempFilePath;
        volatile ParsedPptxResponse parsed;
        volatile ExtractionResult extraction;
        volatile PlanResult planResult;
        volatile Permit bulkheadPermit;

        PipelineExecutionContext(
                String jobId,
                String adminUserId,
                String traceId,
                String sourceFilename,
                String subjectName,
                CourseConfigHint hint,
                byte[] fileBytes,
                Path tempFilePath,
                long startedNanos
        ) {
            this.jobId = jobId;
            this.adminUserId = adminUserId;
            this.traceId = traceId;
            this.sourceFilename = sourceFilename;
            this.subjectName = subjectName;
            this.hint = hint;
            this.fileBytes = fileBytes;
            this.tempFilePath = tempFilePath;
            this.startedNanos = startedNanos;
        }

        void deleteTempFileQuietly() {
            Path p = this.tempFilePath;
            this.tempFilePath = null;
            if (p != null) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            }
        }
    }

    private final AgentScopeProperties properties;
    private final PptPipelineJobStore jobStore;
    private final PptPipelineBridgeClient bridgeClient;
    private final AgentSequentialPipeline sequentialPipeline;
    private final Iter2TripleExtractionService tripleExtractor;
    private final CourseSyllabusPlannerService syllabusPlanner;
    private final AgentObservabilityStore observabilityStore;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ExecutorService coordinatorExecutor;
    private final ExecutorService stageExecutor;
    private final ExecutorService fanoutExecutor;
    private final Scheduler fanoutScheduler;
    private final ScheduledExecutorService heartbeatScheduler;
    private final boolean ownsExecutors;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<EmittingHandle>> jobEmitters = new ConcurrentHashMap<>();
    private volatile AgentBulkheadDispatcher bulkheadDispatcher;

    @Autowired(required = false)
    public void setBulkheadDispatcher(AgentBulkheadDispatcher bulkheadDispatcher) {
        this.bulkheadDispatcher = bulkheadDispatcher;
    }

    @Autowired
    public PptPipelineOrchestrator(
            AgentScopeProperties properties,
            PptPipelineJobStore jobStore,
            PptPipelineBridgeClient bridgeClient,
            AgentSequentialPipeline sequentialPipeline,
            Iter2TripleExtractionService tripleExtractor,
            CourseSyllabusPlannerService syllabusPlanner,
            ObjectProvider<AgentObservabilityStore> observabilityProvider,
            ObjectMapper objectMapper
    ) {
        this(
                properties,
                jobStore,
                bridgeClient,
                sequentialPipeline,
                tripleExtractor,
                syllabusPlanner,
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable(),
                objectMapper,
                Clock.systemUTC(),
                new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16),
                        Thread.ofPlatform().daemon(true).name("ppt-coord-", 0).factory(),
                        new ThreadPoolExecutor.AbortPolicy()),
                new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(16),
                        Thread.ofPlatform().daemon(true).name("ppt-stage-", 0).factory(),
                        new ThreadPoolExecutor.AbortPolicy()),
                new ThreadPoolExecutor(4, 8, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
                        Thread.ofPlatform().daemon(true).name("ppt-fanout-", 0).factory(),
                        new ThreadPoolExecutor.AbortPolicy()),
                true
        );
    }

    PptPipelineOrchestrator(
            AgentScopeProperties properties,
            PptPipelineJobStore jobStore,
            PptPipelineBridgeClient bridgeClient,
            AgentSequentialPipeline sequentialPipeline,
            Iter2TripleExtractionService tripleExtractor,
            CourseSyllabusPlannerService syllabusPlanner,
            AgentObservabilityStore observabilityStore,
            ObjectMapper objectMapper,
            Clock clock,
            ExecutorService coordinatorExecutor,
            ExecutorService stageExecutor,
            ExecutorService fanoutExecutor
    ) {
        this(
                properties,
                jobStore,
                bridgeClient,
                sequentialPipeline,
                tripleExtractor,
                syllabusPlanner,
                observabilityStore,
                objectMapper,
                clock,
                coordinatorExecutor,
                stageExecutor,
                fanoutExecutor,
                false
        );
    }

    private PptPipelineOrchestrator(
            AgentScopeProperties properties,
            PptPipelineJobStore jobStore,
            PptPipelineBridgeClient bridgeClient,
            AgentSequentialPipeline sequentialPipeline,
            Iter2TripleExtractionService tripleExtractor,
            CourseSyllabusPlannerService syllabusPlanner,
            AgentObservabilityStore observabilityStore,
            ObjectMapper objectMapper,
            Clock clock,
            ExecutorService coordinatorExecutor,
            ExecutorService stageExecutor,
            ExecutorService fanoutExecutor,
            boolean ownsExecutors
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.jobStore = jobStore;
        this.bridgeClient = bridgeClient;
        this.sequentialPipeline = sequentialPipeline == null ? new AgentSequentialPipeline() : sequentialPipeline;
        this.tripleExtractor = tripleExtractor;
        this.syllabusPlanner = syllabusPlanner;
        this.observabilityStore = observabilityStore;
        this.objectMapper = objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.coordinatorExecutor = coordinatorExecutor;
        this.stageExecutor = stageExecutor;
        this.fanoutExecutor = fanoutExecutor;
        this.fanoutScheduler = Schedulers.fromExecutorService(this.fanoutExecutor, "ppt-fanout-sched");
        ScheduledThreadPoolExecutor hb = new ScheduledThreadPoolExecutor(1,
                Thread.ofPlatform().daemon(true).name("ppt-sse-hb-", 0).factory());
        hb.setRemoveOnCancelPolicy(true);
        hb.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.heartbeatScheduler = hb;
        this.ownsExecutors = ownsExecutors;
    }

    public PptPipelineJobSummary startMultipartJob(
            String adminUserId,
            MultipartFile file,
            String subjectName,
            String mode,
            Long existingCourseId,
            int targetSpaceId,
            String courseCode,
            String courseTitle,
            String term,
            String description,
            String versionName
    ) {
        if (file == null || file.isEmpty()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "请上传非空的 .pptx 课件文件。", true);
        }
        long maxBytes = properties.getPptPipeline().getMaxFileBytes();
        if (file.getSize() > maxBytes) {
            throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "PPTX_FILE_TOO_LARGE",
                    "上传课件超过大小上限（" + (maxBytes / (1024 * 1024)) + " MB）。", true);
        }
        Path tempFile;
        try {
            tempFile = Files.createTempFile("slp-pptx-", ".pptx");
            file.transferTo(tempFile);
        } catch (IOException ioEx) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "无法读取上传的课件文件。", true, ioEx);
        }
        try {
            return startJob(adminUserId, new StartJobRequest(
                    file.getOriginalFilename(),
                    null,
                    tempFile,
                    subjectName,
                    mode,
                    existingCourseId,
                    targetSpaceId,
                    courseCode,
                    courseTitle,
                    term,
                    description,
                    versionName
            ));
        } catch (RuntimeException ex) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException ignored) {
            }
            throw ex;
        }
    }

    public PptPipelineJobSummary startJob(String adminUserId, StartJobRequest req) {
        if (!properties.getPptPipeline().isEnabled()) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "PPT_PIPELINE_DISABLED",
                    "PPT 智能建课流水线当前未启用。", false);
        }
        if (adminUserId == null || adminUserId.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "管理员身份无效，请重新登录。", true);
        }
        if (req == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "建课任务参数不能为空。", true);
        }
        if (req.targetSpaceId() != CONTROLLED_SPACE_ID) {
            throw new AiFailure(HttpStatus.FORBIDDEN, "WRITABLE_SPACE_FORBIDDEN",
                    "仅允许向多学科课程图空间 3 受控写入，禁止写入空间 " + req.targetSpaceId() + "。", true);
        }
        String safeFilename = sanitizeFilename(req.filename());
        if (!safeFilename.toLowerCase(Locale.ROOT).endsWith(".pptx")) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE",
                    "仅支持 .pptx 格式的 PowerPoint 课件文件。", true);
        }
        byte[] bytes = req.fileBytes();
        Path tempPath = req.tempFilePath();
        long fileLength;
        if (tempPath != null && Files.isRegularFile(tempPath)) {
            try {
                fileLength = Files.size(tempPath);
            } catch (IOException ex) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "无法读取上传的课件临时文件。", true, ex);
            }
        } else {
            fileLength = bytes == null ? 0L : bytes.length;
        }
        if (fileLength == 0L) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_PPTX_FILE", "上传的 PPTX 课件内容为空。", true);
        }
        long maxBytes = properties.getPptPipeline().getMaxFileBytes();
        if (fileLength > maxBytes) {
            throw new AiFailure(HttpStatus.PAYLOAD_TOO_LARGE, "PPTX_FILE_TOO_LARGE",
                    "上传课件超过大小上限（" + (maxBytes / (1024 * 1024)) + " MB）。", true);
        }
        String normalizedMode = (req.mode() != null && "ATTACH_EXISTING".equalsIgnoreCase(req.mode().trim()))
                ? "ATTACH_EXISTING"
                : "CREATE_NEW";
        if ("ATTACH_EXISTING".equals(normalizedMode)
                && (req.existingCourseId() == null || req.existingCourseId() <= 0)) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST,
                    "追加入库模式必须指定有效的目标课程 ID。", true);
        }

        String jobId = "ppt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String traceId = resolveOrGenerateTraceId();
        Instant now = clock.instant();
        Instant expiresAt = now.plus(properties.getPptPipeline().getJobTtl());
        String subjectTag = req.subjectName() == null ? "" : EvidenceAndAntiCheatMiddleware.scrubModelOutput(req.subjectName()).trim();

        PptPipelineJob initialJob = new PptPipelineJob(
                jobId,
                adminUserId.trim(),
                PptJobStatus.QUEUED,
                5,
                "QUEUED",
                "任务已入队，准备解析课件与抽取图谱三元组...",
                safeFilename,
                subjectTag,
                CONTROLLED_SPACE_ID,
                traceId,
                now.toString(),
                now.toString(),
                expiresAt.toString(),
                null,
                null,
                null
        );
        jobStore.save(initialJob);

        CourseConfigHint hint = new CourseConfigHint(
                normalizedMode,
                req.existingCourseId(),
                CONTROLLED_SPACE_ID,
                req.courseCode(),
                req.courseTitle(),
                req.term(),
                req.description(),
                req.versionName()
        );
        PipelineExecutionContext execCtx = new PipelineExecutionContext(
                jobId, adminUserId.trim(), traceId, safeFilename, subjectTag, hint, bytes, tempPath, System.nanoTime());

        Permit permit = bulkheadDispatcher != null ? bulkheadDispatcher.acquire(BulkheadDomain.PPT_PIPELINE) : null;
        execCtx.bulkheadPermit = permit;
        try {
            coordinatorExecutor.execute(() -> runPipelineAsync(execCtx));
        } catch (RejectedExecutionException rejected) {
            execCtx.deleteTempFileQuietly();
            if (permit != null) {
                permit.release();
            }
            PptPipelineJob failed = initialJob.withProgress(
                    PptJobStatus.FAILED, 5, "FAILED",
                    "PPT 建课后台工作队列繁忙，请稍后再试。",
                    clock.instant().toString(),
                    "PPT 建课后台工作队列繁忙，请稍后再试。",
                    null, null
            );
            jobStore.save(failed);
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY",
                    "PPT 建课队列当前繁忙，请稍后重试。", true, rejected);
        }

        return initialJob.toSummary();
    }

    public List<PptPipelineJobSummary> listJobs(String adminUserId) {
        return jobStore.listByAdmin(adminUserId).stream()
                .map(PptPipelineJob::toSummary)
                .toList();
    }

    public PptPipelineJobView getJob(String adminUserId, String jobId) {
        return requireOwnedJob(adminUserId, jobId).toView();
    }

    public SseEmitter streamJob(String adminUserId, String jobId) {
        PptPipelineJob job = requireOwnedJob(adminUserId, jobId);
        long timeoutMillis = Math.min(200_000L, Math.max(60_000L, properties.getPptPipeline().getStageTimeout().toMillis() * 2L));
        SseEmitter emitter = new SseEmitter(timeoutMillis);

        CopyOnWriteArrayList<EmittingHandle> emitters =
                jobEmitters.computeIfAbsent(job.jobId(), k -> new CopyOnWriteArrayList<>());
        EmittingHandle handle = new EmittingHandle(emitter, emitters, job.jobId());
        emitters.add(handle);

        ScheduledFuture<?> heartbeat = heartbeatScheduler.scheduleAtFixedRate(
                () -> {
                    if (!handle.send("heartbeat", Map.of("jobId", job.jobId(), "timestamp", clock.instant().toString()), false)) {
                        handle.cleanup();
                    }
                },
                SSE_HEARTBEAT_SECONDS,
                SSE_HEARTBEAT_SECONDS,
                TimeUnit.SECONDS
        );
        handle.attachHeartbeat(heartbeat);

        emitter.onCompletion(handle::cleanup);
        emitter.onTimeout(() -> {
            handle.cleanup();
            handle.completeEmitter();
        });
        emitter.onError(err -> handle.cleanup());

        boolean sent = handle.send(eventNameForStatus(job.status()), job.toView(), job.status().isStreamTerminal());
        if (!sent || job.status().isStreamTerminal()) {
            handle.cleanup();
        }
        return emitter;
    }

    public PipelineCommitOutcome commitJob(
            String adminUserId,
            String jobId,
            CommitDraftRequest request,
            String authorizationHeader
    ) {
        long startedNanos = System.nanoTime();
        PptPipelineJob job = requireOwnedJob(adminUserId, jobId);
        if (job.status() == PptJobStatus.EXPIRED) {
            throw new AiFailure(HttpStatus.GONE, "PPT_JOB_EXPIRED", "草案审校任务已超过有效期，请重新上传解析。", true);
        }
        if (job.status() == PptJobStatus.CANCELLED) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_CANCELLED", "任务已取消，无法提交入库。", true);
        }
        if ((job.status() == PptJobStatus.COMPLETED || job.status() == PptJobStatus.DEGRADED_EXPORT_PENDING)
                && job.commitOutcome() != null) {
            return job.commitOutcome();
        }
        if (job.status() != PptJobStatus.PENDING_REVIEW) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_NOT_READY",
                    "当前任务处于「" + job.status() + "」阶段，尚未进入待审校态。", true);
        }

        CommitPayloadParts parts = resolveCommitParts(job, request);
        if (parts.courseDraft().targetSpaceId() == null || parts.courseDraft().targetSpaceId() != CONTROLLED_SPACE_ID) {
            throw new AiFailure(HttpStatus.FORBIDDEN, "WRITABLE_SPACE_FORBIDDEN",
                    "仅允许向受控多学科图空间 3 提交建课与三元组。", true);
        }

        String lockOwner = UUID.randomUUID().toString();
        if (!jobStore.tryAcquireCommitLock(job.jobId(), lockOwner, properties.getPptPipeline().getLockTtl())) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_COMMIT_IN_PROGRESS",
                    "该建课任务正在提交入库中，请勿重复点击。", true);
        }

        try {
            PptPipelineJob latest = requireOwnedJob(adminUserId, jobId);
            if ((latest.status() == PptJobStatus.COMPLETED || latest.status() == PptJobStatus.DEGRADED_EXPORT_PENDING)
                    && latest.commitOutcome() != null) {
                return latest.commitOutcome();
            }

            PptPipelineJob committing = latest.withProgress(
                    PptJobStatus.COMMITTING, 85, "COMMITTING",
                    "已通过审校确认，正在提交课程/题库落库并写入图空间 3...",
                    clock.instant().toString(), null, null, null
            );
            jobStore.save(committing);
            publishJobUpdate(committing);

            Map<String, Object> importPayload = buildImportPayload(parts);
            PipelineCommitOutcome outcome = bridgeClient.commitCourseToLearningService(
                    importPayload,
                    authorizationHeader,
                    "ppt-commit-" + latest.jobId(),
                    latest.traceId()
            );

            boolean degraded = "DEGRADED_EXPORT_PENDING".equalsIgnoreCase(outcome.graphSyncStatus());
            PptJobStatus finalStatus = degraded ? PptJobStatus.DEGRADED_EXPORT_PENDING : PptJobStatus.COMPLETED;
            PptPipelineJob finished = committing.withProgress(
                    finalStatus,
                    100,
                    finalStatus.name(),
                    outcome.graphSyncMessage(),
                    clock.instant().toString(),
                    null,
                    null,
                    outcome
            );
            jobStore.save(finished);
            publishJobUpdate(finished);
            recordObservability(latest.traceId(), adminUserId, latest.jobId(), finalStatus.name(),
                    elapsedMs(startedNanos), degraded ? "DEGRADED" : "SUCCESS");
            return outcome;
        } catch (RuntimeException ex) {
            // 无论校验 400 还是业务服务短暂不可用，均回退至 PENDING_REVIEW 保留既有草案便于修改重试
            PptPipelineJob rollback = job.withProgress(
                    PptJobStatus.PENDING_REVIEW,
                    100,
                    "PENDING_REVIEW",
                    "建课提交未完成，已回退至待审校状态，可修正草案后重试。",
                    clock.instant().toString(),
                    EvidenceAndAntiCheatMiddleware.scrubModelOutput(ex.getMessage()),
                    null,
                    null
            );
            jobStore.save(rollback);
            recordObservability(job.traceId(), adminUserId, job.jobId(), "COMMIT_ERROR",
                    elapsedMs(startedNanos), "ERROR");
            throw ex;
        } finally {
            jobStore.releaseCommitLock(job.jobId(), lockOwner);
        }
    }

    public Map<String, Object> cancelJob(String adminUserId, String jobId) {
        PptPipelineJob job = requireOwnedJob(adminUserId, jobId);
        if (job.status() == PptJobStatus.COMPLETED || job.status() == PptJobStatus.DEGRADED_EXPORT_PENDING) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_ALREADY_COMMITTED",
                    "任务已完成建课入库，无法取消。", true);
        }
        if (job.status() != PptJobStatus.CANCELLED) {
            PptPipelineJob cancelled = job.withProgress(
                    PptJobStatus.CANCELLED,
                    job.progressPercent(),
                    "CANCELLED",
                    "管理员已取消该建课任务。",
                    clock.instant().toString(),
                    "任务已取消",
                    null,
                    null
            );
            jobStore.save(cancelled);
            publishJobUpdate(cancelled);
        }
        return Map.of("jobId", job.jobId(), "cancelled", true);
    }

    public ExportedTriplesFile exportPendingTriples(String adminUserId, String jobId, String format) {
        PptPipelineJob job = requireOwnedJob(adminUserId, jobId);
        List<ExtractedTripleDraft> triples = resolveExportableTriples(job);
        String normFmt = format == null ? "json" : format.trim().toLowerCase(Locale.ROOT);
        if ("csv".equals(normFmt)) {
            byte[] csvBytes = buildCsvBytes(triples);
            return new ExportedTriplesFile(
                    "pending-triples-" + job.jobId() + ".csv",
                    "text/csv;charset=UTF-8",
                    csvBytes
            );
        }
        try {
            byte[] jsonBytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(triples);
            return new ExportedTriplesFile(
                    "pending-triples-" + job.jobId() + ".json",
                    "application/json;charset=UTF-8",
                    jsonBytes
            );
        } catch (RuntimeException ex) {
            throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_SERIALIZATION_FAILED",
                    "待补录三元组 JSON 序列化失败。", false, ex);
        }
    }

    private void runPipelineAsync(PipelineExecutionContext ctx) {
        String prevTrace = MDC.get(TraceHeaders.MDC_KEY);
        applyTraceMdc(ctx.traceId);
        try {
            List<StageDefinition<PipelineExecutionContext>> stages = List.of(
                    new StageDefinition<>(
                            "PARSING",
                            "Stage 1/2：正在校验 PPTX 魔数并逐页结构化提取文本...",
                            20,
                            this::executeParseStage
                    ),
                    new StageDefinition<>(
                            "EXTRACTING",
                            "Stage 2/2：正在并行调度 iter2 三元组抽取与课程章节/题库编排...",
                            55,
                            this::executeParallelAgentsStage
                    )
            );

            sequentialPipeline.execute(
                    ctx,
                    stages,
                    properties.getPptPipeline().getStageTimeout(),
                    stageExecutor,
                    ctx.traceId,
                    stage -> updateJobStage(ctx.jobId, stage)
            );

            if (isJobCancelled(ctx.jobId)) {
                return;
            }

            PipelineReviewDraft reviewDraft = assembleReviewDraft(ctx);
            PptPipelineJob current = jobStore.findById(ctx.jobId).orElse(null);
            if (current == null || current.status() == PptJobStatus.CANCELLED) {
                return;
            }
            PptPipelineJob ready = current.withProgress(
                    PptJobStatus.PENDING_REVIEW,
                    100,
                    "PENDING_REVIEW",
                    "iter2 抽取与课程大纲草案已就绪，请审校勾选三元组并核对课程题库后受控提交。",
                    clock.instant().toString(),
                    null,
                    reviewDraft,
                    null
            );
            jobStore.save(ready);
            publishJobUpdate(ready);
            recordObservability(ctx.traceId, ctx.adminUserId, ctx.jobId, "REVIEW_READY",
                    elapsedMs(ctx.startedNanos), "SUCCESS");
        } catch (RuntimeException ex) {
            if (isJobCancelled(ctx.jobId)) {
                return;
            }
            String errMsg = EvidenceAndAntiCheatMiddleware.scrubModelOutput(ex.getMessage());
            if (errMsg.isBlank()) {
                errMsg = "PPT 智能建课流水线处理失败，请检查模型及解析服务状态。";
            }
            PptPipelineJob existing = jobStore.findById(ctx.jobId).orElse(null);
            if (existing != null && existing.status() != PptJobStatus.CANCELLED) {
                PptPipelineJob failed = existing.withProgress(
                        PptJobStatus.FAILED,
                        existing.progressPercent(),
                        "FAILED",
                        errMsg,
                        clock.instant().toString(),
                        errMsg,
                        null,
                        null
                );
                jobStore.save(failed);
                publishJobUpdate(failed);
            }
            recordObservability(ctx.traceId, ctx.adminUserId, ctx.jobId, "FAILED",
                    elapsedMs(ctx.startedNanos), "ERROR");
        } finally {
            if (ctx.bulkheadPermit != null) {
                ctx.bulkheadPermit.release();
            }
            ctx.fileBytes = null;
            ctx.deleteTempFileQuietly();
            restoreTraceMdc(prevTrace);
        }
    }

    private void executeParseStage(PipelineExecutionContext ctx) {
        if (isJobCancelled(ctx.jobId)) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_CANCELLED", "任务已取消。", true);
        }
        ParsedPptxResponse parsed;
        if (ctx.tempFilePath != null) {
            parsed = bridgeClient.parsePptxSlides(ctx.sourceFilename, ctx.tempFilePath, ctx.traceId);
            ctx.deleteTempFileQuietly();
        } else {
            parsed = bridgeClient.parsePptxSlides(ctx.sourceFilename, ctx.fileBytes, ctx.traceId);
        }
        ctx.fileBytes = null;
        if (parsed.totalSlides() > properties.getPptPipeline().getMaxSlides()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, "PPT_TOO_MANY_SLIDES",
                    "课件总页数（" + parsed.totalSlides() + "）超出单次解析上限（"
                            + properties.getPptPipeline().getMaxSlides() + " 页）。", true);
        }
        ctx.parsed = parsed;
    }

    private void executeParallelAgentsStage(PipelineExecutionContext ctx) {
        if (isJobCancelled(ctx.jobId)) {
            throw new AiFailure(HttpStatus.CONFLICT, "PPT_JOB_CANCELLED", "任务已取消。", true);
        }
        Mono<ExtractionResult> extractMono = Mono.fromCallable(() -> {
            String prev = MDC.get(TraceHeaders.MDC_KEY);
            applyTraceMdc(ctx.traceId);
            try {
                return tripleExtractor.extract(ctx.parsed, ctx.subjectName, ctx.traceId);
            } finally {
                restoreTraceMdc(prev);
            }
        }).subscribeOn(fanoutScheduler);

        Mono<PlanResult> planMono = Mono.fromCallable(() -> {
            String prev = MDC.get(TraceHeaders.MDC_KEY);
            applyTraceMdc(ctx.traceId);
            try {
                return syllabusPlanner.plan(ctx.parsed, ctx.subjectName, ctx.hint, ctx.traceId);
            } finally {
                restoreTraceMdc(prev);
            }
        }).subscribeOn(fanoutScheduler);

        Duration timeout = properties.getPptPipeline().getStageTimeout();
        var tuple = Mono.zip(extractMono, planMono).block(timeout);
        if (tuple == null) {
            throw new AiFailure(HttpStatus.GATEWAY_TIMEOUT, "PPT_PIPELINE_STAGE_TIMEOUT",
                    "智能抽取与课程编排未能返回有效结果。", true);
        }
        ctx.extraction = tuple.getT1();
        ctx.planResult = tuple.getT2();
    }

    private void updateJobStage(String jobId, StageDefinition<PipelineExecutionContext> stage) {
        PptPipelineJob existing = jobStore.findById(jobId).orElse(null);
        if (existing == null || existing.status() == PptJobStatus.CANCELLED) {
            return;
        }
        PptJobStatus status = "PARSING".equals(stage.stageName())
                ? PptJobStatus.PARSING
                : PptJobStatus.EXTRACTING;
        PptPipelineJob updated = existing.withProgress(
                status,
                stage.progressPercent(),
                stage.stageName(),
                stage.runningMessage(),
                clock.instant().toString(),
                null,
                null,
                null
        );
        jobStore.save(updated);
        publishJobUpdate(updated);
    }

    private PipelineReviewDraft assembleReviewDraft(PipelineExecutionContext ctx) {
        ExtractionResult ext = ctx.extraction;
        PlanResult plan = ctx.planResult;
        ParsedPptxResponse parsed = ctx.parsed;

        int kpCount = plan.chapters().stream().mapToInt(ch -> ch.knowledgePoints().size()).sum();
        List<SlidePayload> previews = parsed.slides().stream()
                .map(s -> new SlidePayload(
                        s.slideNo(),
                        PptJsonSupport.truncate(EvidenceAndAntiCheatMiddleware.scrubModelOutput(s.title()), 120),
                        PptJsonSupport.truncate(EvidenceAndAntiCheatMiddleware.scrubModelOutput(s.bodyText()), MAX_SLIDE_PREVIEW_CHARS),
                        PptJsonSupport.truncate(EvidenceAndAntiCheatMiddleware.scrubModelOutput(s.notesText()), 240),
                        s.charCount()
                ))
                .toList();

        PipelineStats stats = new PipelineStats(
                parsed.totalSlides(),
                parsed.parsedSlides(),
                ext.chunkCount(),
                ext.rawTripleCount(),
                ext.filteredSelfLoops(),
                ext.deduplicatedCount(),
                ext.existingGraphCount(),
                ext.newTripleCount(),
                plan.chapters().size(),
                kpCount,
                plan.questionDrafts().size(),
                elapsedMs(ctx.startedNanos),
                ext.verbatimMatchedCount(),
                ext.guardFlaggedCount(),
                ext.recoveryCandidateCount()
        );
        return new PipelineReviewDraft(
                plan.courseDraft(),
                plan.chapters(),
                plan.questionDrafts(),
                ext.triples(),
                previews,
                stats
        );
    }

    private record CommitPayloadParts(
            CourseDraft courseDraft,
            List<ChapterDraft> chapters,
            List<QuestionDraft> questions,
            List<ExtractedTripleDraft> selectedTriples
    ) { }

    private CommitPayloadParts resolveCommitParts(PptPipelineJob job, CommitDraftRequest request) {
        PipelineReviewDraft baseDraft = job.draft();
        CourseDraft rawCourse = request != null && request.courseDraft() != null
                ? request.courseDraft()
                : (baseDraft != null ? baseDraft.courseDraft() : null);
        if (rawCourse == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "缺少课程配置草案数据。", true);
        }
        String normMode = (rawCourse.mode() != null && "ATTACH_EXISTING".equalsIgnoreCase(rawCourse.mode().trim()))
                ? "ATTACH_EXISTING" : "CREATE_NEW";
        CourseDraft cleanCourse = new CourseDraft(
                normMode,
                rawCourse.existingCourseId(),
                rawCourse.targetSpaceId(),
                rawCourse.courseCode(),
                rawCourse.courseTitle(),
                rawCourse.term(),
                rawCourse.description(),
                rawCourse.sourceFilename() != null ? rawCourse.sourceFilename() : job.sourceFilename(),
                rawCourse.versionName()
        );

        List<ChapterDraft> chapters = request != null && request.chapters() != null
                ? request.chapters()
                : (baseDraft != null ? baseDraft.chapters() : List.of());
        if (chapters == null || chapters.isEmpty()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "课程草案至少需要包含 1 个章节。", true);
        }

        List<QuestionDraft> questions = request != null && request.questionDrafts() != null
                ? request.questionDrafts()
                : (baseDraft != null ? baseDraft.questionDrafts() : List.of());

        List<ExtractedTripleDraft> rawTriples;
        boolean explicitApprovedList = request != null && request.approvedTriples() != null;
        if (request != null && (request.approvedTriples() != null || request.triples() != null)) {
            rawTriples = request.resolvedTriples();
        } else {
            rawTriples = baseDraft != null ? baseDraft.triples() : List.of();
        }

        boolean anyExplicitSelection = rawTriples.stream().anyMatch(ExtractedTripleDraft::selected);
        List<ExtractedTripleDraft> selectedTriples = rawTriples.stream()
                .filter(t -> t != null && hasNonBlankTriple(t))
                .filter(t -> {
                    if (t.selected()) {
                        return true;
                    }
                    // 若调用方显式通过 approvedTriples 传入极简手动条目（无 id 与 graphStatus 且整体未携带 selected 标记），允许放行
                    return explicitApprovedList && !anyExplicitSelection && t.id() == null && t.graphStatus() == null;
                })
                .toList();

        return new CommitPayloadParts(cleanCourse, chapters, questions == null ? List.of() : questions, selectedTriples);
    }

    private static boolean hasNonBlankTriple(ExtractedTripleDraft t) {
        return t.subject() != null && !t.subject().isBlank()
                && t.predicate() != null && !t.predicate().isBlank()
                && t.object() != null && !t.object().isBlank();
    }

    private static Map<String, Object> buildImportPayload(CommitPayloadParts parts) {
        CourseDraft c = parts.courseDraft();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mode", c.mode());
        if (c.existingCourseId() != null) {
            payload.put("existingCourseId", c.existingCourseId());
        }
        payload.put("targetSpaceId", CONTROLLED_SPACE_ID);
        payload.put("courseCode", c.courseCode());
        payload.put("courseTitle", c.courseTitle());
        payload.put("term", c.term());
        payload.put("description", c.description());
        payload.put("sourceFilename", c.sourceFilename());
        payload.put("versionName", c.versionName());
        payload.put("chapters", parts.chapters());
        payload.put("questionDrafts", parts.questions());

        List<Map<String, Object>> triples = new ArrayList<>(parts.selectedTriples().size());
        for (ExtractedTripleDraft t : parts.selectedTriples()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("subject", t.subject().trim());
            m.put("predicate", t.predicate().trim());
            m.put("object", t.object().trim());
            m.put("sourceDocument", t.sourceDocument() == null ? c.sourceFilename() : t.sourceDocument());
            m.put("section", t.section());
            m.put("slideNumbers", t.slideNumbers());
            m.put("evidenceQuote", t.evidenceQuote());
            m.put("subjectName", t.subjectName() != null && !t.subjectName().isBlank() ? t.subjectName() : c.courseTitle());
            triples.add(m);
        }
        payload.put("triples", triples);
        return payload;
    }

    private PptPipelineJob requireOwnedJob(String adminUserId, String jobId) {
        if (adminUserId == null || adminUserId.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录管理员账号。", true);
        }
        if (jobId == null || jobId.isBlank()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "任务 ID 不能为空。", true);
        }
        PptPipelineJob job = jobStore.findById(jobId.trim())
                .orElseThrow(() -> new AiFailure(HttpStatus.NOT_FOUND, "PPT_JOB_NOT_FOUND", "未找到对应的 PPT 建课任务。", true));
        if (!adminUserId.trim().equals(job.adminUserId())) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权访问其他管理员的 PPT 建课任务。", true);
        }
        return job;
    }

    private boolean isJobCancelled(String jobId) {
        return jobStore.findById(jobId)
                .map(j -> j.status() == PptJobStatus.CANCELLED)
                .orElse(false);
    }

    private static List<ExtractedTripleDraft> resolveExportableTriples(PptPipelineJob job) {
        if (job.commitOutcome() != null) {
            if (!job.commitOutcome().pendingExportTriples().isEmpty()) {
                return job.commitOutcome().pendingExportTriples();
            }
            if (!job.commitOutcome().failedTriples().isEmpty()) {
                List<ExtractedTripleDraft> converted = new ArrayList<>();
                int idx = 1;
                for (FailedTripleItem f : job.commitOutcome().failedTriples()) {
                    converted.add(new ExtractedTripleDraft(
                            "failed-" + idx++, f.subject(), f.predicate(), f.object(),
                            0.0, "FAILED", false, job.sourceFilename(), f.reason(),
                            List.of(), "", job.subjectTag()));
                }
                return converted;
            }
        }
        if (job.draft() != null && !job.draft().triples().isEmpty()) {
            return job.draft().triples().stream().filter(ExtractedTripleDraft::selected).toList();
        }
        return List.of();
    }

    private static byte[] buildCsvBytes(List<ExtractedTripleDraft> triples) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("subject,predicate,object,sourceDocument,section,slideNumbers,evidenceQuote,subjectName\n");
        for (ExtractedTripleDraft t : triples) {
            String slides = t.slideNumbers() == null ? ""
                    : t.slideNumbers().stream().map(String::valueOf).reduce((a, b) -> a + ";" + b).orElse("");
            sb.append(csvCell(t.subject())).append(',')
                    .append(csvCell(t.predicate())).append(',')
                    .append(csvCell(t.object())).append(',')
                    .append(csvCell(t.sourceDocument())).append(',')
                    .append(csvCell(t.section())).append(',')
                    .append(csvCell(slides)).append(',')
                    .append(csvCell(t.evidenceQuote())).append(',')
                    .append(csvCell(t.subjectName())).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csvCell(String raw) {
        String clean = EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw).replace('\r', ' ').replace('\n', ' ').trim();
        return edu.wfust.learning.common.CsvSanitizer.quoteAlways(clean);
    }

    private void publishJobUpdate(PptPipelineJob job) {
        CopyOnWriteArrayList<EmittingHandle> emitters = jobEmitters.get(job.jobId());
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        String eventName = eventNameForStatus(job.status());
        PptPipelineJobView view = job.toView();
        boolean terminal = job.status().isStreamTerminal();
        for (EmittingHandle handle : emitters) {
            if (!handle.send(eventName, view, terminal) || terminal) {
                handle.cleanup();
            }
        }
        if (emitters.isEmpty()) {
            jobEmitters.remove(job.jobId(), emitters);
        }
    }

    private final class EmittingHandle {
        private final SseEmitter emitter;
        private final CopyOnWriteArrayList<EmittingHandle> ownerList;
        private final String jobId;
        private final ReentrantLock writeLock = new ReentrantLock();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private volatile ScheduledFuture<?> heartbeat;

        private EmittingHandle(SseEmitter emitter, CopyOnWriteArrayList<EmittingHandle> ownerList, String jobId) {
            this.emitter = emitter;
            this.ownerList = ownerList;
            this.jobId = jobId;
        }

        void attachHeartbeat(ScheduledFuture<?> future) {
            if (closed.get()) {
                future.cancel(false);
            } else {
                this.heartbeat = future;
            }
        }

        boolean send(String eventName, Object data, boolean completeAfter) {
            writeLock.lock();
            try {
                if (closed.get()) {
                    return false;
                }
                emitter.send(SseEmitter.event().name(eventName).data(data));
                if (completeAfter) {
                    closed.set(true);
                    emitter.complete();
                }
                return true;
            } catch (IOException | IllegalStateException ex) {
                closed.set(true);
                return false;
            } finally {
                writeLock.unlock();
            }
        }

        void completeEmitter() {
            writeLock.lock();
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
            } finally {
                writeLock.unlock();
            }
        }

        void cleanup() {
            if (closed.compareAndSet(false, true)) {
                // already marked closed below
            }
            ScheduledFuture<?> hb = this.heartbeat;
            if (hb != null) {
                hb.cancel(false);
            }
            ownerList.remove(this);
            if (ownerList.isEmpty()) {
                jobEmitters.remove(jobId, ownerList);
            }
        }
    }

    private static String eventNameForStatus(PptJobStatus status) {
        if (status == null) {
            return "progress";
        }
        return switch (status) {
            case PENDING_REVIEW -> "review_ready";
            case COMPLETED, DEGRADED_EXPORT_PENDING -> "completed";
            case FAILED, CANCELLED, EXPIRED -> "error";
            default -> "progress";
        };
    }

    private void recordObservability(
            String traceId,
            String adminUserId,
            String jobId,
            String stage,
            long durationMs,
            String status
    ) {
        if (observabilityStore == null) {
            return;
        }
        observabilityStore.recordPptPipelineRun(
                traceId,
                adminUserId,
                jobId,
                stage,
                durationMs,
                status,
                List.of("Iter2TripleExtractor", "CourseSyllabusPlanner")
        );
    }

    private static String sanitizeFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return "";
        }
        int slash = Math.max(rawFilename.lastIndexOf('/'), rawFilename.lastIndexOf('\\'));
        String base = slash >= 0 ? rawFilename.substring(slash + 1) : rawFilename;
        return base.replaceAll("[\\p{Cntrl}\"]", "").trim();
    }

    private static String resolveOrGenerateTraceId() {
        String mdc = MDC.get(TraceHeaders.MDC_KEY);
        if (mdc != null && !mdc.isBlank()) {
            return mdc.trim();
        }
        return "ppt-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private static void applyTraceMdc(String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId.trim());
        } else {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
    }

    private static void restoreTraceMdc(String previous) {
        if (previous != null && !previous.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, previous);
        } else {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    @Override
    public void destroy() {
        fanoutScheduler.dispose();
        heartbeatScheduler.shutdownNow();
        if (ownsExecutors) {
            coordinatorExecutor.shutdownNow();
            stageExecutor.shutdownNow();
            fanoutExecutor.shutdownNow();
        }
    }
}
