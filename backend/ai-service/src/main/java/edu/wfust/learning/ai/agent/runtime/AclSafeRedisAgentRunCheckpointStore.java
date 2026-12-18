package edu.wfust.learning.ai.agent.runtime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AclSafeRedisAgentStateStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.AgentStateSanitizer;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.state.AgentState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 生产 Redis 6/7 命令 ACL 兼容的步级快照持久化实现：
 * <ul>
 *     <li>严格仅使用单键 {@code GET} / {@code SET EX} / {@code DEL}，前缀锁定 {@code slp:as:run:} 与 {@code slp:as:ckpt:}；</li>
 *     <li>通过紧凑单键索引 {@code slp:as:run:idx:{runId}} 查询步列表与最新步号，严禁 {@code KEYS}/{@code SCAN}/{@code LRANGE}；</li>
 *     <li>落盘前强制经 {@link AgentStateSanitizer} 与 {@link EvidenceAndAntiCheatMiddleware} 双重脱敏；</li>
 *     <li>Redis 写入成功时不双写内存副本，避免过期后本机读脏；Redis 故障时自动退回 {@link BoundedInMemoryAgentRunCheckpointStore}。</li>
 * </ul>
 */
public class AclSafeRedisAgentRunCheckpointStore implements AgentRunCheckpointStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisAgentRunCheckpointStore.class);

    private final StringRedisTemplate redis;
    private final AgentScopeProperties properties;
    private final BoundedInMemoryAgentRunCheckpointStore fallback;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AclSafeRedisAgentRunCheckpointStore(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            BoundedInMemoryAgentRunCheckpointStore fallback
    ) {
        this(redis, properties, fallback, Clock.systemUTC());
    }

    public AclSafeRedisAgentRunCheckpointStore(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            BoundedInMemoryAgentRunCheckpointStore fallback,
            Clock clock
    ) {
        this.redis = redis;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.fallback = fallback == null
                ? new BoundedInMemoryAgentRunCheckpointStore(this.properties.getRuntime().getMaxMemoryRuns(), clock)
                : fallback;
        this.objectMapper = new ObjectMapper();
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public void saveRunMetadata(RunMetadataEnvelope metadata, Duration ttl) {
        if (metadata == null || metadata.runId() == null || metadata.runId().isBlank()) {
            return;
        }
        RunMetadataEnvelope scrubbed = sanitizeMetadata(metadata, ttl);
        if (!useRedis()) {
            fallback.saveRunMetadata(scrubbed, ttl);
            return;
        }
        String key = runMetaKey(scrubbed.runId());
        try {
            String json = objectMapper.writeValueAsString(scrubbed);
            redis.opsForValue().set(key, json, effectiveTtl(ttl));
        } catch (Exception ex) {
            log.warn("Redis SET failed for run metadata (runId={}), falling back to memory: {}",
                    scrubbed.runId(), ex.getMessage());
            fallback.saveRunMetadata(scrubbed, ttl);
        }
    }

    @Override
    public Optional<RunMetadataEnvelope> loadRunMetadata(String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        if (!useRedis()) {
            return fallback.loadRunMetadata(runId);
        }
        String key = runMetaKey(runId);
        try {
            String raw = redis.opsForValue().get(key);
            if (raw != null && !raw.isBlank()) {
                RunMetadataEnvelope env = objectMapper.readValue(raw, RunMetadataEnvelope.class);
                if (env != null && (env.expiresAtEpochMs() <= 0L || clock.millis() < env.expiresAtEpochMs())) {
                    return Optional.of(env);
                }
                return Optional.empty();
            }
            return fallback.loadRunMetadata(runId);
        } catch (Exception ex) {
            log.warn("Redis GET failed for run metadata (runId={}), falling back to memory: {}",
                    runId, ex.getMessage());
            return fallback.loadRunMetadata(runId);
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
        int maxEntryBytes = properties.getSession().getMaxEntryBytes();
        CheckpointEnvelope scrubbed = sanitizeCheckpoint(checkpoint, ttl, maxEntryBytes);
        CheckpointSummary effectiveSummary = summary == null
                ? scrubbed.toSummary(0, 0L, "")
                : new CheckpointSummary(
                summary.stepIndex(),
                summary.loopState(),
                summary.stopReason(),
                scrubText(summary.summary(), 180),
                summary.tokenEstimate(),
                summary.durationMs(),
                scrubbed.sanitizedAgentStateJson() != null && !scrubbed.sanitizedAgentStateJson().isBlank(),
                summary.timestamp()
        );

        if (!useRedis()) {
            fallback.saveCheckpoint(scrubbed, effectiveSummary, ttl, maxCheckpointsPerRun);
            return;
        }

        Duration effectiveTtl = effectiveTtl(ttl);
        String ckptKey = checkpointKey(scrubbed.runId(), scrubbed.stepIndex());
        String idxKey = runIndexKey(scrubbed.runId());
        try {
            String ckptJson = serializeBoundedCheckpoint(scrubbed, maxEntryBytes);
            redis.opsForValue().set(ckptKey, ckptJson, effectiveTtl);

            List<CheckpointSummary> updatedIndex = loadIndexListFromRedis(idxKey);
            updatedIndex.removeIf(item -> item.stepIndex() == effectiveSummary.stepIndex());
            updatedIndex.add(effectiveSummary);
            updatedIndex.sort(Comparator.comparingInt(CheckpointSummary::stepIndex));

            int cap = Math.max(1, maxCheckpointsPerRun);
            while (updatedIndex.size() > cap) {
                CheckpointSummary evicted = updatedIndex.remove(0);
                try {
                    redis.delete(checkpointKey(scrubbed.runId(), evicted.stepIndex()));
                } catch (RuntimeException ignored) {
                }
            }
            String idxJson = objectMapper.writeValueAsString(new RunStepIndexEnvelope(updatedIndex));
            redis.opsForValue().set(idxKey, idxJson, effectiveTtl);
        } catch (Exception ex) {
            log.warn("Redis SET failed for checkpoint (runId={}, step={}), falling back to memory: {}",
                    scrubbed.runId(), scrubbed.stepIndex(), ex.getMessage());
            fallback.saveCheckpoint(scrubbed, effectiveSummary, ttl, maxCheckpointsPerRun);
        }
    }

    @Override
    public Optional<CheckpointEnvelope> loadCheckpoint(String runId, int stepIndex) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        if (!useRedis()) {
            return fallback.loadCheckpoint(runId, stepIndex);
        }
        try {
            String raw = redis.opsForValue().get(checkpointKey(runId, stepIndex));
            if (raw != null && !raw.isBlank()) {
                CheckpointEnvelope env = objectMapper.readValue(raw, CheckpointEnvelope.class);
                if (env != null && (env.expiresAtEpochMs() <= 0L || clock.millis() < env.expiresAtEpochMs())) {
                    return Optional.of(env);
                }
                return Optional.empty();
            }
            return fallback.loadCheckpoint(runId, stepIndex);
        } catch (Exception ex) {
            log.warn("Redis GET failed for checkpoint (runId={}, step={}), falling back to memory: {}",
                    runId, stepIndex, ex.getMessage());
            return fallback.loadCheckpoint(runId, stepIndex);
        }
    }

    @Override
    public Optional<CheckpointEnvelope> loadLatestCheckpoint(String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        if (!useRedis()) {
            return fallback.loadLatestCheckpoint(runId);
        }
        List<CheckpointSummary> summaries = listCheckpointSummaries(runId);
        if (summaries.isEmpty()) {
            return fallback.loadLatestCheckpoint(runId);
        }
        CheckpointSummary latest = summaries.get(summaries.size() - 1);
        return loadCheckpoint(runId, latest.stepIndex());
    }

    @Override
    public List<CheckpointSummary> listCheckpointSummaries(String runId) {
        if (runId == null || runId.isBlank()) {
            return List.of();
        }
        if (!useRedis()) {
            return fallback.listCheckpointSummaries(runId);
        }
        try {
            List<CheckpointSummary> items = loadIndexListFromRedis(runIndexKey(runId));
            return items.isEmpty() ? fallback.listCheckpointSummaries(runId) : List.copyOf(items);
        } catch (Exception ex) {
            log.warn("Redis GET failed for checkpoint index (runId={}), falling back to memory: {}",
                    runId, ex.getMessage());
            return fallback.listCheckpointSummaries(runId);
        }
    }

    private List<CheckpointSummary> loadIndexListFromRedis(String idxKey) {
        try {
            String raw = redis.opsForValue().get(idxKey);
            if (raw == null || raw.isBlank()) {
                return new ArrayList<>();
            }
            RunStepIndexEnvelope env = objectMapper.readValue(raw, RunStepIndexEnvelope.class);
            if (env == null || env.steps() == null) {
                return new ArrayList<>();
            }
            return new ArrayList<>(env.steps());
        } catch (Exception ex) {
            return new ArrayList<>();
        }
    }

    private String serializeBoundedCheckpoint(CheckpointEnvelope env, int maxEntryBytes) throws Exception {
        String json = objectMapper.writeValueAsString(env);
        if (json.getBytes(StandardCharsets.UTF_8).length <= maxEntryBytes) {
            return json;
        }
        // 单键超限时先缩减 AgentState 热消息量，仍超限则只保留 warmSummary + offloadedArtifactIds + executionPlan
        if (env.sanitizedAgentStateJson() != null) {
            try {
                AgentState parsed = AgentState.fromJsonString(env.sanitizedAgentStateJson());
                AgentState compacted = AgentStateSanitizer.sanitizeState(parsed, Math.max(2048, maxEntryBytes / 3));
                CheckpointEnvelope smaller = new CheckpointEnvelope(
                        env.runId(), env.studentId(), env.sessionId(), env.questionDigest(), env.socraticMode(),
                        env.routedIntent(), env.stepIndex(), env.loopState(), env.stopReason(),
                        compacted == null ? null : compacted.toJson(),
                        env.warmSummary(), env.offloadedArtifactIds(), env.steeringInstructions(),
                        scrubText(env.partialAnswerSnapshot(), 1000), env.executionPlan(), env.timestamp(), env.expiresAtEpochMs()
                );
                String smallerJson = objectMapper.writeValueAsString(smaller);
                if (smallerJson.getBytes(StandardCharsets.UTF_8).length <= maxEntryBytes) {
                    return smallerJson;
                }
            } catch (Exception ignored) {
            }
        }
        CheckpointEnvelope minimal = new CheckpointEnvelope(
                env.runId(), env.studentId(), env.sessionId(), env.questionDigest(), env.socraticMode(),
                env.routedIntent(), env.stepIndex(), env.loopState(), env.stopReason(),
                null,
                env.warmSummary(), env.offloadedArtifactIds(), env.steeringInstructions(),
                scrubText(env.partialAnswerSnapshot(), 800), env.executionPlan(), env.timestamp(), env.expiresAtEpochMs()
        );
        return objectMapper.writeValueAsString(minimal);
    }

    private CheckpointEnvelope sanitizeCheckpoint(CheckpointEnvelope raw, Duration ttl, int maxEntryBytes) {
        String sanitizedStateJson = raw.sanitizedAgentStateJson();
        if (sanitizedStateJson != null && !sanitizedStateJson.isBlank()) {
            try {
                AgentState parsed = AgentState.fromJsonString(sanitizedStateJson);
                AgentState sanitized = AgentStateSanitizer.sanitizeState(parsed, Math.max(4096, maxEntryBytes - 4096));
                if (sanitized != null) {
                    scrubStateMessagesInPlace(sanitized);
                    sanitizedStateJson = sanitized.toJson();
                } else {
                    sanitizedStateJson = null;
                }
            } catch (Exception ex) {
                log.debug("Failed to sanitize AgentState JSON for checkpoint step={}: {}", raw.stepIndex(), ex.getMessage());
                sanitizedStateJson = null;
            }
        }
        List<String> cleanSteer = raw.steeringInstructions() == null
                ? List.of()
                : raw.steeringInstructions().stream()
                .map(s -> scrubText(s, 500))
                .filter(s -> !s.isBlank())
                .toList();
        long exp = raw.expiresAtEpochMs() > 0L
                ? raw.expiresAtEpochMs()
                : clock.millis() + effectiveTtl(ttl).toMillis();
        return new CheckpointEnvelope(
                raw.runId(),
                raw.studentId(),
                raw.sessionId(),
                scrubText(raw.questionDigest(), 120),
                raw.socraticMode(),
                raw.routedIntent(),
                raw.stepIndex(),
                raw.loopState(),
                raw.stopReason(),
                sanitizedStateJson,
                scrubText(raw.warmSummary(), 2000),
                raw.offloadedArtifactIds(),
                cleanSteer,
                scrubText(raw.partialAnswerSnapshot(), 4000),
                raw.executionPlan(),
                raw.timestamp(),
                exp
        );
    }

    private RunMetadataEnvelope sanitizeMetadata(RunMetadataEnvelope raw, Duration ttl) {
        long exp = raw.expiresAtEpochMs() > 0L
                ? raw.expiresAtEpochMs()
                : clock.millis() + effectiveTtl(ttl).toMillis();
        return new RunMetadataEnvelope(
                raw.runId(),
                raw.studentId(),
                raw.sessionId(),
                scrubText(raw.questionDigest(), 120),
                raw.socraticMode(),
                raw.routedIntent(),
                raw.latestState(),
                raw.stopReason(),
                raw.latestStepIndex(),
                raw.checkpointCount(),
                raw.resumable(),
                raw.completed(),
                raw.updatedAt(),
                exp
        );
    }

    private static void scrubStateMessagesInPlace(AgentState state) {
        if (state == null || state.contextMutable() == null) {
            return;
        }
        List<Msg> msgs = state.contextMutable();
        for (int i = 0; i < msgs.size(); i++) {
            Msg m = msgs.get(i);
            if (m == null || m.getContent() == null) {
                continue;
            }
            boolean changed = false;
            List<ContentBlock> rebuilt = new ArrayList<>(m.getContent().size());
            for (ContentBlock b : m.getContent()) {
                if (b instanceof TextBlock tb && tb.getText() != null) {
                    String clean = scrubMsgText(tb.getText());
                    if (!clean.equals(tb.getText())) {
                        changed = true;
                    }
                    rebuilt.add(TextBlock.builder().text(clean).build());
                } else if (b instanceof ToolResultBlock trb && trb.getOutput() != null) {
                    boolean trbChanged = false;
                    List<ContentBlock> out = new ArrayList<>(trb.getOutput().size());
                    for (ContentBlock inner : trb.getOutput()) {
                        if (inner instanceof TextBlock itb && itb.getText() != null) {
                            String clean = scrubMsgText(itb.getText());
                            if (!clean.equals(itb.getText())) {
                                trbChanged = true;
                            }
                            out.add(TextBlock.builder().text(clean).build());
                        } else {
                            out.add(inner);
                        }
                    }
                    if (trbChanged) {
                        changed = true;
                        rebuilt.add(new ToolResultBlock(trb.getId(), trb.getName(), out, trb.getMetadata(), trb.getState()));
                    } else {
                        rebuilt.add(trb);
                    }
                } else {
                    rebuilt.add(b);
                }
            }
            if (changed) {
                if (m instanceof ToolResultMessage) {
                    msgs.set(i, new ToolResultMessage(rebuilt.stream().map(ToolResultBlock.class::cast).toList()));
                } else {
                    msgs.set(i, m.withContent(rebuilt));
                }
            }
        }
    }

    private static String scrubMsgText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw));
        return scrubbed == null ? "" : scrubbed;
    }

    private static String scrubText(String text, int maxLen) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(text));
        if (scrubbed == null) {
            return "";
        }
        scrubbed = scrubbed.trim();
        return scrubbed.length() <= maxLen ? scrubbed : scrubbed.substring(0, maxLen);
    }

    private boolean useRedis() {
        return redis != null && !"memory".equalsIgnoreCase(properties.getSession().getStore());
    }

    private Duration effectiveTtl(Duration ttl) {
        if (ttl == null || ttl.compareTo(Duration.ofMinutes(1)) < 0) {
            return properties.getRuntime().getCheckpointTtl();
        }
        return ttl;
    }

    private String keyPrefix() {
        String prefix = properties.getSession().getKeyPrefix();
        if (prefix == null || prefix.isBlank() || !prefix.startsWith("slp:")) {
            return "slp:as:";
        }
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private String runMetaKey(String runId) {
        return keyPrefix() + "run:" + AclSafeRedisAgentStateStore.sanitizeSegment(runId);
    }

    private String runIndexKey(String runId) {
        return keyPrefix() + "run:idx:" + AclSafeRedisAgentStateStore.sanitizeSegment(runId);
    }

    private String checkpointKey(String runId, int stepIndex) {
        return keyPrefix() + "ckpt:" + AclSafeRedisAgentStateStore.sanitizeSegment(runId) + ":" + Math.max(0, stepIndex);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record RunStepIndexEnvelope(List<CheckpointSummary> steps) {
    }
}
