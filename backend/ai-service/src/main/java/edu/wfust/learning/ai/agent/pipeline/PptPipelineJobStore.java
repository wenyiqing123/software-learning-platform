package edu.wfust.learning.ai.agent.pipeline;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptJobStatus;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * PPT 建课流水线任务检查点与分布式防重锁存储：
 * - 所有 Key 均落在 {@code slp:as:ppt:*} 命名空间；
 * - 严格仅使用 GET、SET EX、SET NX EX、DEL 四类白名单命令（绝不调用 EXISTS/hasKey/HSET/SCAN/KEYS/EVAL）；
 * - 严禁写入 .pptx 原始二进制或任何后台系统约束提示词正文；
 * - 支持 agentscope.session.store=memory 与 Redis 故障时自动降级到有界内存。
 */
@Service
public class PptPipelineJobStore {
    private static final Logger log = LoggerFactory.getLogger(PptPipelineJobStore.class);
    private static final int MAX_ADMIN_INDEX_JOBS = 20;

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final boolean useRedis;
    private final Duration jobTtl;
    private final int maxEntryBytes;
    private final int maxMemoryJobs;
    private final Clock clock;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final Object memoryLock = new Object();
    private final Map<String, StoredJobEntry> memoryJobs = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<String, MemoryLockEntry> memoryLocks = new LinkedHashMap<>();

    private record StoredJobEntry(PptPipelineJob job, Instant physicalExpiresAt) { }

    private record MemoryLockEntry(String ownerToken, Instant expiresAt) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record AdminJobIndex(List<String> jobIds) { }

    @Autowired
    public PptPipelineJobStore(
            ObjectProvider<StringRedisTemplate> redisProvider,
            AgentScopeProperties properties
    ) {
        this(
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                properties,
                Clock.systemUTC()
        );
    }

    public PptPipelineJobStore(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            Clock clock
    ) {
        AgentScopeProperties props = properties == null ? new AgentScopeProperties() : properties;
        AgentScopeProperties.Session session = props.getSession();
        AgentScopeProperties.PptPipeline pptProps = props.getPptPipeline();
        String basePrefix = session.getKeyPrefix();
        String safeBase = (basePrefix != null && basePrefix.startsWith("slp:")) ? basePrefix : "slp:as:";
        this.keyPrefix = safeBase + "ppt:";
        this.redis = redis;
        this.useRedis = redis != null && !"memory".equalsIgnoreCase(session.getStore());
        this.jobTtl = pptProps.getJobTtl() == null ? Duration.ofHours(24) : pptProps.getJobTtl();
        this.maxEntryBytes = Math.max(32768, pptProps.getMaxEntryBytes());
        this.maxMemoryJobs = Math.max(8, pptProps.getMaxMemoryJobs());
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void save(PptPipelineJob rawJob) {
        Objects.requireNonNull(rawJob, "job must not be null");
        PptPipelineJob sanitized = sanitizeJob(rawJob);
        Instant now = clock.instant();
        Instant physicalExpiry = now.plus(jobTtl).plus(Duration.ofMinutes(10));

        saveMemory(sanitized, physicalExpiry);
        if (!useRedis) {
            return;
        }
        try {
            String payload = jsonMapper.writeValueAsString(sanitized);
            if (payload.getBytes(StandardCharsets.UTF_8).length > maxEntryBytes) {
                log.warn("PPT pipeline job={} payload exceeds maxEntryBytes={}, stripping slide previews before Redis persist",
                        sanitized.jobId(), maxEntryBytes);
                PptPipelineJob compact = compactForStorage(sanitized);
                payload = jsonMapper.writeValueAsString(compact);
            }
            if (payload.getBytes(StandardCharsets.UTF_8).length <= maxEntryBytes) {
                redis.opsForValue().set(jobKey(sanitized.jobId()), payload, jobTtl.plus(Duration.ofMinutes(10)));
                registerAdminJob(sanitized.adminUserId(), sanitized.jobId());
            }
        } catch (Exception ex) {
            log.warn("Redis unavailable when saving PPT pipeline job={}: {}", sanitized.jobId(), ex.getMessage());
        }
    }

    public Optional<PptPipelineJob> findById(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return Optional.empty();
        }
        String trimmed = jobId.trim();
        PptPipelineJob found = null;
        if (useRedis) {
            try {
                String raw = redis.opsForValue().get(jobKey(trimmed));
                if (raw != null && !raw.isBlank()) {
                    found = jsonMapper.readValue(raw, PptPipelineJob.class);
                }
            } catch (Exception ex) {
                log.warn("Redis unavailable when loading PPT pipeline job={}: {}", trimmed, ex.getMessage());
            }
        }
        if (found == null) {
            found = readMemory(trimmed);
        }
        if (found == null) {
            return Optional.empty();
        }
        return Optional.of(checkLogicalExpiration(found));
    }

    public List<PptPipelineJob> listByAdmin(String adminUserId) {
        if (adminUserId == null || adminUserId.isBlank()) {
            return List.of();
        }
        String normAdmin = normalizeAdmin(adminUserId);
        List<String> candidateIds = new ArrayList<>();
        if (useRedis) {
            try {
                String indexJson = redis.opsForValue().get(adminIndexKey(normAdmin));
                if (indexJson != null && !indexJson.isBlank()) {
                    AdminJobIndex index = jsonMapper.readValue(indexJson, AdminJobIndex.class);
                    if (index != null && index.jobIds() != null) {
                        candidateIds.addAll(index.jobIds());
                    }
                }
            } catch (Exception ex) {
                log.warn("Redis unavailable when reading PPT pipeline index for admin={}: {}", normAdmin, ex.getMessage());
            }
        }

        Map<String, PptPipelineJob> byId = new LinkedHashMap<>();
        for (String id : candidateIds) {
            findById(id).filter(j -> normAdmin.equals(j.adminUserId()))
                    .ifPresent(j -> byId.put(j.jobId(), j));
        }

        synchronized (memoryLock) {
            Instant now = clock.instant();
            for (StoredJobEntry entry : memoryJobs.values()) {
                if (entry.physicalExpiresAt().isAfter(now) && normAdmin.equals(entry.job().adminUserId())) {
                    byId.putIfAbsent(entry.job().jobId(), checkLogicalExpiration(entry.job()));
                }
            }
        }

        return byId.values().stream()
                .sorted(Comparator.comparing(PptPipelineJob::createdAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(MAX_ADMIN_INDEX_JOBS)
                .toList();
    }

    public void delete(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return;
        }
        String trimmed = jobId.trim();
        synchronized (memoryLock) {
            memoryJobs.remove(trimmed);
            memoryLocks.remove(trimmed);
        }
        if (useRedis) {
            try {
                redis.delete(jobKey(trimmed));
            } catch (RuntimeException ex) {
                log.warn("Redis delete failed for PPT job={}: {}", trimmed, ex.getMessage());
            }
        }
    }

    public boolean tryAcquireCommitLock(String jobId, String ownerToken, Duration lease) {
        if (jobId == null || jobId.isBlank() || ownerToken == null || ownerToken.isBlank()) {
            return false;
        }
        String trimmedId = jobId.trim();
        Duration effectiveLease = lease == null || lease.isZero() || lease.isNegative()
                ? Duration.ofSeconds(30) : lease;
        if (useRedis) {
            try {
                Boolean acquired = redis.opsForValue().setIfAbsent(lockKey(trimmedId), ownerToken, effectiveLease);
                return Boolean.TRUE.equals(acquired);
            } catch (RuntimeException ex) {
                log.warn("Redis commit lock fallback to memory for job={}: {}", trimmedId, ex.getMessage());
            }
        }
        synchronized (memoryLock) {
            Instant now = clock.instant();
            MemoryLockEntry existing = memoryLocks.get(trimmedId);
            if (existing != null && existing.expiresAt().isAfter(now)) {
                return false;
            }
            memoryLocks.put(trimmedId, new MemoryLockEntry(ownerToken, now.plus(effectiveLease)));
            return true;
        }
    }

    public void releaseCommitLock(String jobId, String ownerToken) {
        if (jobId == null || jobId.isBlank() || ownerToken == null) {
            return;
        }
        String trimmedId = jobId.trim();
        if (useRedis) {
            try {
                String current = redis.opsForValue().get(lockKey(trimmedId));
                if (ownerToken.equals(current)) {
                    redis.delete(lockKey(trimmedId));
                }
            } catch (RuntimeException ex) {
                log.warn("Redis unlock failed for PPT job={}: {}", trimmedId, ex.getMessage());
            }
        }
        synchronized (memoryLock) {
            MemoryLockEntry existing = memoryLocks.get(trimmedId);
            if (existing != null && ownerToken.equals(existing.ownerToken())) {
                memoryLocks.remove(trimmedId);
            }
        }
    }

    private PptPipelineJob checkLogicalExpiration(PptPipelineJob job) {
        if (job.status() == PptJobStatus.PENDING_REVIEW && job.expiresAt() != null && !job.expiresAt().isBlank()) {
            try {
                if (clock.instant().isAfter(Instant.parse(job.expiresAt()))) {
                    return job.withProgress(
                            PptJobStatus.EXPIRED,
                            job.progressPercent(),
                            "EXPIRED",
                            "草案审校已超过 24 小时有效期，请重新上传解析。",
                            clock.instant().toString(),
                            "草案已过期",
                            null,
                            null
                    );
                }
            } catch (RuntimeException ignored) {
                // ignore malformed timestamp
            }
        }
        return job;
    }

    private void saveMemory(PptPipelineJob job, Instant physicalExpiry) {
        synchronized (memoryLock) {
            Instant now = clock.instant();
            memoryJobs.entrySet().removeIf(e -> !e.getValue().physicalExpiresAt().isAfter(now));
            while (memoryJobs.size() >= maxMemoryJobs) {
                String oldest = memoryJobs.keySet().iterator().next();
                memoryJobs.remove(oldest);
            }
            memoryJobs.put(job.jobId(), new StoredJobEntry(job, physicalExpiry));
        }
    }

    private PptPipelineJob readMemory(String jobId) {
        synchronized (memoryLock) {
            StoredJobEntry entry = memoryJobs.get(jobId);
            if (entry == null) {
                return null;
            }
            if (!entry.physicalExpiresAt().isAfter(clock.instant())) {
                memoryJobs.remove(jobId);
                return null;
            }
            return entry.job();
        }
    }

    private void registerAdminJob(String adminUserId, String jobId) {
        if (!useRedis) return;
        String indexKey = adminIndexKey(normalizeAdmin(adminUserId));
        try {
            List<String> updated = new ArrayList<>();
            String raw = redis.opsForValue().get(indexKey);
            if (raw != null && !raw.isBlank()) {
                AdminJobIndex parsed = jsonMapper.readValue(raw, AdminJobIndex.class);
                if (parsed != null && parsed.jobIds() != null) {
                    for (String id : parsed.jobIds()) {
                        if (id != null && !id.isBlank() && !id.equals(jobId)) {
                            updated.add(id);
                        }
                    }
                }
            }
            updated.addFirst(jobId);
            if (updated.size() > MAX_ADMIN_INDEX_JOBS) {
                updated = new ArrayList<>(updated.subList(0, MAX_ADMIN_INDEX_JOBS));
            }
            redis.opsForValue().set(indexKey, jsonMapper.writeValueAsString(new AdminJobIndex(updated)), jobTtl.plus(Duration.ofMinutes(10)));
        } catch (Exception ex) {
            log.debug("Failed to update admin PPT job index: {}", ex.getMessage());
        }
    }

    private static PptPipelineJob sanitizeJob(PptPipelineJob job) {
        String safeStageMsg = EvidenceAndAntiCheatMiddleware.scrubModelOutput(job.stageMessage());
        String safeErrMsg = job.errorMessage() == null ? null : EvidenceAndAntiCheatMiddleware.scrubModelOutput(job.errorMessage());
        PptPipelineModels.PipelineReviewDraft safeDraft = job.draft();
        if (safeDraft != null && safeDraft.courseDraft() != null) {
            var cd = safeDraft.courseDraft();
            var safeCourse = new PptPipelineModels.CourseDraft(
                    cd.mode(),
                    cd.existingCourseId(),
                    cd.targetSpaceId(),
                    cd.courseCode(),
                    EvidenceAndAntiCheatMiddleware.scrubModelOutput(cd.courseTitle()),
                    cd.term(),
                    EvidenceAndAntiCheatMiddleware.scrubModelOutput(cd.description()),
                    cd.sourceFilename(),
                    EvidenceAndAntiCheatMiddleware.scrubModelOutput(cd.versionName())
            );
            safeDraft = new PptPipelineModels.PipelineReviewDraft(
                    safeCourse,
                    safeDraft.chapters(),
                    safeDraft.questionDrafts(),
                    safeDraft.triples(),
                    safeDraft.slidePreviews(),
                    safeDraft.stats()
            );
        }
        return new PptPipelineJob(
                job.jobId(),
                normalizeAdmin(job.adminUserId()),
                job.status(),
                job.progressPercent(),
                job.currentStage(),
                safeStageMsg,
                job.sourceFilename(),
                job.subjectTag(),
                job.targetSpaceId(),
                job.traceId(),
                job.createdAt(),
                job.updatedAt(),
                job.expiresAt(),
                safeErrMsg,
                safeDraft,
                job.commitOutcome()
        );
    }

    private static PptPipelineJob compactForStorage(PptPipelineJob job) {
        if (job.draft() == null) {
            return job;
        }
        var d = job.draft();
        var compactDraft = new PptPipelineModels.PipelineReviewDraft(
                d.courseDraft(),
                d.chapters(),
                d.questionDrafts(),
                d.triples(),
                List.of(),
                d.stats()
        );
        return job.withProgress(
                job.status(),
                job.progressPercent(),
                job.currentStage(),
                job.stageMessage(),
                job.updatedAt(),
                job.errorMessage(),
                compactDraft,
                job.commitOutcome()
        );
    }

    static String normalizeAdmin(String adminUserId) {
        return adminUserId == null ? "" : adminUserId.trim();
    }

    String jobKey(String jobId) {
        return keyPrefix + "job:" + jobId.trim();
    }

    String adminIndexKey(String adminUserId) {
        return keyPrefix + "jobs:" + adminUserId.trim();
    }

    String lockKey(String jobId) {
        return keyPrefix + "lock:" + jobId.trim();
    }
}
