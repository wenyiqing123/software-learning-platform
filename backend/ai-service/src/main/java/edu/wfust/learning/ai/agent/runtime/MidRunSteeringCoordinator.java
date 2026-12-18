package edu.wfust.learning.ai.agent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AclSafeRedisAgentStateStore;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.runtime.ActiveRunRegistry.ActiveRunHandle;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerAction;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerDirective;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerReceipt;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerRequest;
import edu.wfust.learning.common.ErrorCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 运行中用户中途干预（Mid-run Steering）协调器：
 * <ul>
 *     <li>Redis 通道严格采用单键 JSON（{@code slp:as:steer:{runId}}）+ {@code GET}/{@code SET EX}，严禁 {@code RPUSH}/{@code LPOP}；</li>
 *     <li>强校验学生归属（跨学生 {@code 403}、任务不存在 {@code 404}、已结束或挂起 {@code 409}）；</li>
 *     <li>{@code ABORT} 在写通道的同时即时通知本节点 {@link ActiveRunRegistry} 协作停止。</li>
 * </ul>
 */
public class MidRunSteeringCoordinator {
    private static final Logger log = LoggerFactory.getLogger(MidRunSteeringCoordinator.class);
    private static final int MAX_PENDING_DIRECTIVES = 8;

    private final StringRedisTemplate redis;
    private final AgentScopeProperties properties;
    private final AgentRunCheckpointStore checkpointStore;
    private final ActiveRunRegistry activeRunRegistry;
    private final AgentObservabilityStore observabilityStore;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ReentrantLock memoryLock = new ReentrantLock();
    private final Map<String, SteerEnvelope> memoryFallback;

    public MidRunSteeringCoordinator(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            AgentRunCheckpointStore checkpointStore,
            ActiveRunRegistry activeRunRegistry,
            AgentObservabilityStore observabilityStore
    ) {
        this(redis, properties, checkpointStore, activeRunRegistry, observabilityStore, Clock.systemUTC());
    }

    public MidRunSteeringCoordinator(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            AgentRunCheckpointStore checkpointStore,
            ActiveRunRegistry activeRunRegistry,
            AgentObservabilityStore observabilityStore,
            Clock clock
    ) {
        this.redis = redis;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.checkpointStore = checkpointStore;
        this.activeRunRegistry = activeRunRegistry;
        this.observabilityStore = observabilityStore;
        this.objectMapper = new ObjectMapper();
        this.clock = clock == null ? Clock.systemUTC() : clock;
        int cap = Math.max(32, this.properties.getRuntime().getMaxMemoryRuns());
        this.memoryFallback = new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, SteerEnvelope> eldest) {
                return size() > cap;
            }
        };
    }

    public SteerReceipt submitSteer(String runId, String studentId, SteerRequest request) {
        if (runId == null || !AgentRunModels.SAFE_RUN_ID_PATTERN.matcher(runId.trim()).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "runId 格式无效。", true);
        }
        if (request == null || request.action() == null) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "缺少干预指令动作类型。", true);
        }
        if (request.action() != SteerAction.ABORT && (request.instruction() == null || request.instruction().isBlank())) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST,
                    "追加（APPEND）或转向（REDIRECT）指令必须提供具体补充说明。", true);
        }

        String safeRunId = runId.trim();
        Optional<ActiveRunHandle> activeOpt = activeRunRegistry == null
                ? Optional.empty()
                : activeRunRegistry.find(safeRunId);
        Optional<RunMetadataEnvelope> metaOpt = checkpointStore == null
                ? Optional.empty()
                : checkpointStore.loadRunMetadata(safeRunId);

        if (activeOpt.isEmpty() && metaOpt.isEmpty()) {
            throw new AiFailure(HttpStatus.NOT_FOUND, "RUN_NOT_FOUND", "未找到对应的智能体执行任务或记录已过期。", true);
        }

        String ownerStudentId = activeOpt.map(ActiveRunHandle::studentId)
                .orElseGet(() -> metaOpt.map(RunMetadataEnvelope::studentId).orElse(""));
        if (!Objects.equals(ownerStudentId, studentId)) {
            throw new AiFailure(HttpStatus.FORBIDDEN, ErrorCodes.FORBIDDEN, "无权干预其他学生的智能体运行任务。", true);
        }

        if (activeOpt.isEmpty() && metaOpt.isPresent()) {
            RunMetadataEnvelope meta = metaOpt.get();
            if (meta.completed() || meta.latestState() == null
                    || meta.latestState().isTerminal() || meta.latestState().isPaused()) {
                throw new AiFailure(HttpStatus.CONFLICT, "RUN_ALREADY_FINISHED",
                        "该智能体任务已收敛或已暂停，如需继续请调用断点续跑接口。", true);
            }
        }

        String cleanInstruction = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(request.instruction()));
        if (cleanInstruction == null) {
            cleanInstruction = "";
        }
        if (cleanInstruction.length() > 1000) {
            cleanInstruction = cleanInstruction.substring(0, 1000);
        }

        long nowMs = clock.millis();
        Duration ttl = properties.getRuntime().getSteerTtl();
        long expiresAt = nowMs + Math.max(1000L, ttl.toMillis());

        SteerEnvelope current = loadEnvelope(safeRunId).orElse(
                new SteerEnvelope(safeRunId, studentId, 0L, List.of(), expiresAt));
        long nextSeq = current.latestSeq() + 1L;
        List<SteerDirective> nextDirectives = new ArrayList<>(current.pendingDirectives());
        nextDirectives.add(new SteerDirective(nextSeq, request.action(), cleanInstruction, nowMs));
        while (nextDirectives.size() > MAX_PENDING_DIRECTIVES) {
            nextDirectives.remove(0);
        }
        SteerEnvelope updated = new SteerEnvelope(safeRunId, studentId, nextSeq, nextDirectives, expiresAt);
        saveEnvelope(updated, ttl);

        boolean appliedImmediately = false;
        if (request.action() == SteerAction.ABORT && activeRunRegistry != null) {
            appliedImmediately = activeRunRegistry.triggerAbort(safeRunId);
        }

        if (observabilityStore != null) {
            observabilityStore.recordSteer(request.action());
        }

        String receiptMsg = switch (request.action()) {
            case APPEND -> "已收到补充要求（序号 #" + nextSeq + "），将在下一步推理边界注入。";
            case REDIRECT -> "已收到转向指令（序号 #" + nextSeq + "），将在下一步推理边界重定目标。";
            case ABORT -> appliedImmediately
                    ? "已立即触发安全暂停，当前进度与快照已保留。"
                    : "已登记暂停请求，执行引擎将在最近边界保存快照并暂停。";
        };
        return new SteerReceipt(
                safeRunId,
                nextSeq,
                request.action(),
                true,
                appliedImmediately,
                receiptMsg,
                Instant.ofEpochMilli(nowMs).toString()
        );
    }

    public List<SteerDirective> consumePendingDirectives(String runId, String studentId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        String safeRunId = runId.trim();
        Optional<SteerEnvelope> loaded = loadEnvelope(safeRunId);
        if (loaded.isEmpty()) {
            return List.of();
        }
        SteerEnvelope env = loaded.get();
        if (!Objects.equals(env.studentId(), studentId) || env.pendingDirectives().isEmpty()) {
            return List.of();
        }
        List<SteerDirective> consumed = List.copyOf(env.pendingDirectives());
        // 清空待消费指令同时保留 latestSeq，确保同任务序号单调递增
        SteerEnvelope cleared = new SteerEnvelope(
                safeRunId,
                env.studentId(),
                env.latestSeq(),
                List.of(),
                clock.millis() + Math.max(1000L, properties.getRuntime().getSteerTtl().toMillis())
        );
        saveEnvelope(cleared, properties.getRuntime().getSteerTtl());
        return consumed;
    }

    private Optional<SteerEnvelope> loadEnvelope(String runId) {
        long now = clock.millis();
        if (useRedis()) {
            try {
                String raw = redis.opsForValue().get(steerKey(runId));
                if (raw != null && !raw.isBlank()) {
                    SteerEnvelope env = objectMapper.readValue(raw, SteerEnvelope.class);
                    if (env != null && (env.expiresAtEpochMs() <= 0L || now < env.expiresAtEpochMs())) {
                        return Optional.of(env);
                    }
                    return Optional.empty();
                }
            } catch (Exception ex) {
                log.warn("Steer Redis GET failed for runId={}, falling back to memory: {}", runId, ex.getMessage());
            }
        }
        memoryLock.lock();
        try {
            SteerEnvelope mem = memoryFallback.get(runId);
            if (mem == null) {
                return Optional.empty();
            }
            if (mem.expiresAtEpochMs() > 0L && now >= mem.expiresAtEpochMs()) {
                memoryFallback.remove(runId);
                return Optional.empty();
            }
            return Optional.of(mem);
        } finally {
            memoryLock.unlock();
        }
    }

    private void saveEnvelope(SteerEnvelope envelope, Duration ttl) {
        if (useRedis()) {
            try {
                String json = objectMapper.writeValueAsString(envelope);
                redis.opsForValue().set(steerKey(envelope.runId()), json, ttl);
                return;
            } catch (Exception ex) {
                log.warn("Steer Redis SET failed for runId={}, falling back to memory: {}",
                        envelope.runId(), ex.getMessage());
            }
        }
        memoryLock.lock();
        try {
            memoryFallback.put(envelope.runId(), envelope);
        } finally {
            memoryLock.unlock();
        }
    }

    private boolean useRedis() {
        return redis != null && !"memory".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String steerKey(String runId) {
        String prefix = properties.getSession().getKeyPrefix();
        if (prefix == null || prefix.isBlank() || !prefix.startsWith("slp:")) {
            prefix = "slp:as:";
        }
        if (!prefix.endsWith(":")) {
            prefix = prefix + ":";
        }
        return prefix + "steer:" + AclSafeRedisAgentStateStore.sanitizeSegment(runId);
    }
}
