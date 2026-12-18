package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AclSafeRedisAgentStateStore;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 线程安全的有界内存版步级快照存储：
 * 采用 {@link ReentrantLock} 与 LRU {@link LinkedHashMap}，用于无 Redis 测试与运行期故障平滑降级。
 */
public class BoundedInMemoryAgentRunCheckpointStore implements AgentRunCheckpointStore {
    private final ReentrantLock lock = new ReentrantLock();
    private final Clock clock;
    private final Map<String, RunBucket> runs;

    public BoundedInMemoryAgentRunCheckpointStore(int maxMemoryRuns, Clock clock) {
        int cap = Math.max(16, maxMemoryRuns);
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.runs = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, RunBucket> eldest) {
                return size() > cap;
            }
        };
    }

    @Override
    public void saveRunMetadata(RunMetadataEnvelope metadata, Duration ttl) {
        if (metadata == null || metadata.runId() == null || metadata.runId().isBlank()) {
            return;
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(metadata.runId());
        long exp = resolveExpiry(metadata.expiresAtEpochMs(), ttl);
        RunMetadataEnvelope normalized = new RunMetadataEnvelope(
                metadata.runId(),
                metadata.studentId(),
                metadata.sessionId(),
                metadata.questionDigest(),
                metadata.socraticMode(),
                metadata.routedIntent(),
                metadata.latestState(),
                metadata.stopReason(),
                metadata.latestStepIndex(),
                metadata.checkpointCount(),
                metadata.resumable(),
                metadata.completed(),
                metadata.updatedAt(),
                exp
        );
        lock.lock();
        try {
            RunBucket bucket = runs.computeIfAbsent(safeRun, k -> new RunBucket());
            bucket.metadata = normalized;
            bucket.expiresAtEpochMs = Math.max(bucket.expiresAtEpochMs, exp);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<RunMetadataEnvelope> loadRunMetadata(String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(runId);
        long now = clock.millis();
        lock.lock();
        try {
            RunBucket bucket = runs.get(safeRun);
            if (bucket == null || bucket.metadata == null) {
                return Optional.empty();
            }
            if (bucket.metadata.expiresAtEpochMs() > 0L && now >= bucket.metadata.expiresAtEpochMs()) {
                runs.remove(safeRun);
                return Optional.empty();
            }
            return Optional.of(bucket.metadata);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void saveCheckpoint(
            CheckpointEnvelope checkpoint,
            CheckpointSummary summary,
            Duration ttl,
            int maxCheckpointsPerRun
    ) {
        if (checkpoint == null || checkpoint.runId() == null || checkpoint.runId().isBlank()) {
            return;
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(checkpoint.runId());
        long exp = resolveExpiry(checkpoint.expiresAtEpochMs(), ttl);
        int limit = Math.max(1, maxCheckpointsPerRun);
        CheckpointSummary effectiveSummary = summary != null
                ? summary
                : checkpoint.toSummary(0, 0L, "");

        lock.lock();
        try {
            RunBucket bucket = runs.computeIfAbsent(safeRun, k -> new RunBucket());
            bucket.expiresAtEpochMs = Math.max(bucket.expiresAtEpochMs, exp);
            bucket.checkpoints.put(checkpoint.stepIndex(), checkpoint);
            bucket.summaries.put(checkpoint.stepIndex(), effectiveSummary);
            while (bucket.checkpoints.size() > limit) {
                Integer oldestKey = bucket.checkpoints.firstKey();
                bucket.checkpoints.remove(oldestKey);
                bucket.summaries.remove(oldestKey);
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<CheckpointEnvelope> loadCheckpoint(String runId, int stepIndex) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(runId);
        long now = clock.millis();
        lock.lock();
        try {
            RunBucket bucket = runs.get(safeRun);
            if (bucket == null) {
                return Optional.empty();
            }
            if (bucket.expiresAtEpochMs > 0L && now >= bucket.expiresAtEpochMs) {
                runs.remove(safeRun);
                return Optional.empty();
            }
            CheckpointEnvelope env = bucket.checkpoints.get(stepIndex);
            if (env == null) {
                return Optional.empty();
            }
            if (env.expiresAtEpochMs() > 0L && now >= env.expiresAtEpochMs()) {
                bucket.checkpoints.remove(stepIndex);
                bucket.summaries.remove(stepIndex);
                return Optional.empty();
            }
            return Optional.of(env);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<CheckpointEnvelope> loadLatestCheckpoint(String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(runId);
        long now = clock.millis();
        lock.lock();
        try {
            RunBucket bucket = runs.get(safeRun);
            if (bucket == null || bucket.checkpoints.isEmpty()) {
                return Optional.empty();
            }
            if (bucket.expiresAtEpochMs > 0L && now >= bucket.expiresAtEpochMs) {
                runs.remove(safeRun);
                return Optional.empty();
            }
            Map.Entry<Integer, CheckpointEnvelope> last = bucket.checkpoints.lastEntry();
            if (last == null) {
                return Optional.empty();
            }
            CheckpointEnvelope env = last.getValue();
            if (env.expiresAtEpochMs() > 0L && now >= env.expiresAtEpochMs()) {
                return Optional.empty();
            }
            return Optional.of(env);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public List<CheckpointSummary> listCheckpointSummaries(String runId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(runId);
        long now = clock.millis();
        lock.lock();
        try {
            RunBucket bucket = runs.get(safeRun);
            if (bucket == null) {
                return List.of();
            }
            if (bucket.expiresAtEpochMs > 0L && now >= bucket.expiresAtEpochMs) {
                runs.remove(safeRun);
                return List.of();
            }
            return new ArrayList<>(bucket.summaries.values());
        } finally {
            lock.unlock();
        }
    }

    private long resolveExpiry(long providedExpiry, Duration ttl) {
        if (providedExpiry > 0L) {
            return providedExpiry;
        }
        long millis = ttl == null ? Duration.ofHours(24).toMillis() : Math.max(1000L, ttl.toMillis());
        return clock.millis() + millis;
    }

    private static final class RunBucket {
        RunMetadataEnvelope metadata;
        long expiresAtEpochMs;
        final TreeMap<Integer, CheckpointEnvelope> checkpoints = new TreeMap<>();
        final TreeMap<Integer, CheckpointSummary> summaries = new TreeMap<>();
    }
}
