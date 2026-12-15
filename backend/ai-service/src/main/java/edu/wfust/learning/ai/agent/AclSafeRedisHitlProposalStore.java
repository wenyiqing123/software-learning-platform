package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import io.agentscope.core.util.JsonCodec;
import io.agentscope.core.util.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 生产 Redis ACL 兼容的 HITL 提案与原子锁存储：
 * - 所有 Key 严格落在 {@code slp:as:hitl:*} 命名空间；
 * - 严格仅使用 GET、SET EX、SET NX EX、DEL 四类白名单命令（绝不调用 EXISTS/hasKey/HSET/SCAN/KEYS/EVAL）；
 * - 构造期零网络 IO；提案物理保留比逻辑有效期长 10 分钟，以确保过期后审批准确返回 410 GONE；
 * - Redis 瞬时故障时安全降级到有界内存存储。
 */
public final class AclSafeRedisHitlProposalStore implements HitlProposalStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisHitlProposalStore.class);
    private static final int MAX_USER_PROPOSALS = 30;
    private static final Duration EXPIRED_GRACE_WINDOW = Duration.ofMinutes(10);

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final Duration physicalTtl;
    private final BoundedInMemoryHitlProposalStore fallback;
    private final JsonCodec codec = JsonUtils.getJsonCodec();

    public AclSafeRedisHitlProposalStore(
            StringRedisTemplate redis,
            AgentScopeProperties.Session sessionProps,
            AgentScopeProperties.Hitl hitlProps,
            BoundedInMemoryHitlProposalStore fallback
    ) {
        AgentScopeProperties.Session sProps = sessionProps == null ? new AgentScopeProperties.Session() : sessionProps;
        AgentScopeProperties.Hitl hProps = hitlProps == null ? new AgentScopeProperties.Hitl() : hitlProps;
        this.redis = redis;
        String basePrefix = sProps.getKeyPrefix();
        String safePrefix = (basePrefix != null && basePrefix.startsWith("slp:")) ? basePrefix : "slp:as:";
        this.keyPrefix = safePrefix + "hitl:";
        this.physicalTtl = hProps.getProposalTtl().plus(EXPIRED_GRACE_WINDOW);
        this.fallback = fallback == null
                ? new BoundedInMemoryHitlProposalStore(hProps.getMaxMemoryProposals(), java.time.Clock.systemUTC())
                : fallback;
    }

    @Override
    public void save(HitlProposal proposal) {
        Objects.requireNonNull(proposal, "proposal must not be null");
        fallback.save(proposal);
        if (redis == null) {
            return;
        }
        try {
            String json = codec.toJson(proposal);
            redis.opsForValue().set(propKey(proposal.proposalId()), json, physicalTtl);
            registerUserProposal(proposal.studentId(), proposal.proposalId());
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when saving HITL proposal (id={}): {}", proposal.proposalId(), ex.getMessage());
        }
    }

    @Override
    public Optional<HitlProposal> findById(String proposalId) {
        if (proposalId == null || proposalId.isBlank()) {
            return Optional.empty();
        }
        String trimmed = proposalId.trim();
        if (redis == null) {
            return fallback.findById(trimmed);
        }
        try {
            String raw = redis.opsForValue().get(propKey(trimmed));
            if (raw != null && !raw.isBlank()) {
                return Optional.ofNullable(codec.fromJson(raw, HitlProposal.class));
            }
            return fallback.findById(trimmed);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when reading HITL proposal (id={}): {}", trimmed, ex.getMessage());
            return fallback.findById(trimmed);
        }
    }

    @Override
    public List<HitlProposal> listByStudent(String studentId, String sessionIdFilter) {
        if (studentId == null || studentId.isBlank()) {
            return List.of();
        }
        String normStudent = studentId.trim();
        String normSession = sessionIdFilter == null || sessionIdFilter.isBlank() ? null : sessionIdFilter.trim();
        if (redis == null) {
            return fallback.listByStudent(normStudent, normSession);
        }
        try {
            List<String> ids = readUserIndex(normStudent);
            if (ids.isEmpty()) {
                return fallback.listByStudent(normStudent, normSession);
            }
            List<HitlProposal> result = new ArrayList<>();
            for (String id : ids) {
                Optional<HitlProposal> item = findById(id);
                if (item.isEmpty()) {
                    continue;
                }
                HitlProposal p = item.get();
                if (!normStudent.equals(p.studentId())) {
                    continue;
                }
                if (normSession != null && !normSession.equals(p.sessionId())) {
                    continue;
                }
                result.add(p);
            }
            result.sort(Comparator.comparingLong(HitlProposal::createdAt).reversed());
            return result;
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when listing HITL proposals (student={}): {}", normStudent, ex.getMessage());
            return fallback.listByStudent(normStudent, normSession);
        }
    }

    @Override
    public boolean tryAcquireExecutionLock(String proposalId, String lockToken, Duration lockTtl) {
        if (proposalId == null || proposalId.isBlank() || lockToken == null || lockToken.isBlank()) {
            return false;
        }
        String trimmed = proposalId.trim();
        Duration effectiveTtl = lockTtl == null || lockTtl.toMillis() < 1000L
                ? Duration.ofSeconds(15)
                : lockTtl;
        if (redis == null) {
            return fallback.tryAcquireExecutionLock(trimmed, lockToken, effectiveTtl);
        }
        try {
            Boolean acquired = redis.opsForValue().setIfAbsent(lockKey(trimmed), lockToken, effectiveTtl);
            return Boolean.TRUE.equals(acquired);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when acquiring HITL lock (id={}): {}", trimmed, ex.getMessage());
            return fallback.tryAcquireExecutionLock(trimmed, lockToken, effectiveTtl);
        }
    }

    @Override
    public void releaseExecutionLock(String proposalId, String lockToken) {
        if (proposalId == null || proposalId.isBlank() || lockToken == null || lockToken.isBlank()) {
            return;
        }
        String trimmed = proposalId.trim();
        fallback.releaseExecutionLock(trimmed, lockToken);
        if (redis == null) {
            return;
        }
        try {
            String key = lockKey(trimmed);
            String current = redis.opsForValue().get(key);
            if (lockToken.equals(current)) {
                redis.delete(key);
            }
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when releasing HITL lock (id={}): {}", trimmed, ex.getMessage());
        }
    }

    String propKey(String proposalId) {
        return keyPrefix + "prop:" + AclSafeRedisAgentStateStore.sanitizeSegment(proposalId);
    }

    String lockKey(String proposalId) {
        return keyPrefix + "lock:" + AclSafeRedisAgentStateStore.sanitizeSegment(proposalId);
    }

    String userIndexKey(String studentId) {
        return keyPrefix + "uidx:" + AclSafeRedisAgentStateStore.sanitizeSegment(studentId);
    }

    private void registerUserProposal(String studentId, String proposalId) {
        if (studentId == null || studentId.isBlank() || proposalId == null || proposalId.isBlank()) {
            return;
        }
        List<String> current = new ArrayList<>(readUserIndex(studentId));
        current.remove(proposalId);
        current.add(proposalId);
        if (current.size() > MAX_USER_PROPOSALS) {
            current = new ArrayList<>(current.subList(current.size() - MAX_USER_PROPOSALS, current.size()));
        }
        redis.opsForValue().set(userIndexKey(studentId), codec.toJson(new UserProposalIndex(current)), physicalTtl);
    }

    private List<String> readUserIndex(String studentId) {
        String raw = redis.opsForValue().get(userIndexKey(studentId));
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            UserProposalIndex index = codec.fromJson(raw, UserProposalIndex.class);
            return index == null || index.ids() == null ? List.of() : index.ids();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UserProposalIndex(@JsonProperty("ids") List<String> ids) {
        @JsonCreator
        private UserProposalIndex(@JsonProperty("ids") List<String> ids) {
            this.ids = ids == null ? List.of() : List.copyOf(ids);
        }
    }
}
