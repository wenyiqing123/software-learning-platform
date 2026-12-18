package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import io.agentscope.core.util.JsonCodec;
import io.agentscope.core.util.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 生产 Redis ACL 兼容的分布式 AgentStateStore：
 * - 所有 Key 均落在 {@code slp:as:*} 命名空间；
 * - 严格仅使用 GET、SET EX、DEL 三类白名单命令（绝不调用 EXISTS / hasKey / SCAN / KEYS / LIST / SET / HASH / EVAL）；
 * - 构造期零网络 IO，运行期遇 Redis 瞬时异常自动降级到有界内存存储，确保主链路高可用；
 * - 强制按规范化 userId 隔离，并使用分段防注入清洗防止跨用户键值拼接碰撞。
 */
public final class AclSafeRedisAgentStateStore implements AgentStateStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisAgentStateStore.class);
    private static final int MAX_USER_INDEX_SESSIONS = 64;
    private static final Pattern SAFE_SEGMENT_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final StringRedisTemplate redis;
    private final String keyPrefix;
    private final Duration ttl;
    private final int maxEntryBytes;
    private final BoundedInMemoryAgentStateStore fallback;
    private final JsonCodec codec = JsonUtils.getJsonCodec();

    public AclSafeRedisAgentStateStore(
            StringRedisTemplate redis,
            AgentScopeProperties.Session sessionProps,
            BoundedInMemoryAgentStateStore fallback
    ) {
        AgentScopeProperties.Session props = sessionProps == null ? new AgentScopeProperties.Session() : sessionProps;
        this.redis = redis;
        String prefix = props.getKeyPrefix();
        this.keyPrefix = (prefix != null && prefix.startsWith("slp:")) ? prefix : "slp:as:";
        this.ttl = props.getTtl() == null ? Duration.ofHours(24) : props.getTtl();
        this.maxEntryBytes = Math.max(4096, props.getMaxEntryBytes());
        this.fallback = fallback == null
                ? new BoundedInMemoryAgentStateStore(this.ttl, this.maxEntryBytes, props.getMaxMemorySessions())
                : fallback;
    }

    @Override
    public void save(String userId, String sessionId, String key, State value) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);
        String reqKey = BoundedInMemoryAgentStateStore.requireKey(key);
        Objects.requireNonNull(value, "state value must not be null");

        State toStore = value instanceof AgentState agentState
                ? AgentStateSanitizer.sanitizeState(agentState, maxEntryBytes)
                : value;
        String json = codec.toJson(toStore);
        if (json.getBytes(StandardCharsets.UTF_8).length > maxEntryBytes) {
            log.warn("State payload for key={} exceeds maxEntryBytes={}, skipping Redis persistence and using fallback",
                    reqKey, maxEntryBytes);
            fallback.save(normUser, reqSession, reqKey, toStore);
            return;
        }
        if (redis == null) {
            fallback.save(normUser, reqSession, reqKey, toStore);
            return;
        }
        try {
            redis.opsForValue().set(stateKey(normUser, reqSession, reqKey), json, ttl);
            registerSessionKey(normUser, reqSession, reqKey);
            registerUserSession(normUser, reqSession);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when saving agent state (user={}, key={}): {}, falling back to memory",
                    normUser, reqKey, ex.getMessage());
            fallback.save(normUser, reqSession, reqKey, toStore);
        }
    }

    @Override
    public void save(String userId, String sessionId, String key, List<? extends State> values) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);
        String reqKey = BoundedInMemoryAgentStateStore.requireKey(key);
        Objects.requireNonNull(values, "values must not be null");

        List<? extends State> sanitizedList = sanitizeListIfMessages(values);
        String json = codec.toJson(sanitizedList);
        if (json.getBytes(StandardCharsets.UTF_8).length > maxEntryBytes) {
            log.warn("State list payload for key={} exceeds maxEntryBytes={}, keeping fallback only", reqKey, maxEntryBytes);
            fallback.save(normUser, reqSession, reqKey, sanitizedList);
            return;
        }
        if (redis == null) {
            fallback.save(normUser, reqSession, reqKey, sanitizedList);
            return;
        }
        try {
            redis.opsForValue().set(stateKey(normUser, reqSession, reqKey), json, ttl);
            registerSessionKey(normUser, reqSession, reqKey);
            registerUserSession(normUser, reqSession);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when saving agent list state (user={}, key={}): {}, falling back to memory",
                    normUser, reqKey, ex.getMessage());
            fallback.save(normUser, reqSession, reqKey, sanitizedList);
        }
    }

    @Override
    public <T extends State> Optional<T> get(String userId, String sessionId, String key, Class<T> type) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);
        String reqKey = BoundedInMemoryAgentStateStore.requireKey(key);

        if (redis == null) {
            return fallback.get(normUser, reqSession, reqKey, type);
        }
        try {
            String raw = redis.opsForValue().get(stateKey(normUser, reqSession, reqKey));
            if (raw != null && !raw.isBlank()) {
                T parsed = codec.fromJson(raw, type);
                return Optional.ofNullable(parsed);
            }
            return fallback.get(normUser, reqSession, reqKey, type);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when reading agent state (user={}, key={}): {}, falling back to memory",
                    normUser, reqKey, ex.getMessage());
            return fallback.get(normUser, reqSession, reqKey, type);
        }
    }

    @Override
    public <T extends State> List<T> getList(String userId, String sessionId, String key, Class<T> itemType) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);
        String reqKey = BoundedInMemoryAgentStateStore.requireKey(key);

        if (redis == null) {
            return fallback.getList(normUser, reqSession, reqKey, itemType);
        }
        try {
            String raw = redis.opsForValue().get(stateKey(normUser, reqSession, reqKey));
            if (raw != null && !raw.isBlank()) {
                List<Object> rawItems = codec.fromJson(raw, new TypeReference<List<Object>>() {});
                if (rawItems == null || rawItems.isEmpty()) {
                    return List.of();
                }
                return rawItems.stream().map(item -> codec.convertValue(item, itemType)).toList();
            }
            return fallback.getList(normUser, reqSession, reqKey, itemType);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when reading agent list state (user={}, key={}): {}, falling back to memory",
                    normUser, reqKey, ex.getMessage());
            return fallback.getList(normUser, reqSession, reqKey, itemType);
        }
    }

    @Override
    public boolean exists(String userId, String sessionId) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);

        if (redis == null) {
            return fallback.exists(normUser, reqSession);
        }
        try {
            // 严格使用 GET 而非 hasKey/EXISTS，兼容仅放行 +get +set +del +ping +hello +info 的生产 ACL
            String meta = redis.opsForValue().get(metaKey(normUser, reqSession));
            if (meta != null && !meta.isBlank()) {
                return true;
            }
            return fallback.exists(normUser, reqSession);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable during session exists check (user={}): {}", normUser, ex.getMessage());
            return fallback.exists(normUser, reqSession);
        }
    }

    @Override
    public void delete(String userId, String sessionId) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);

        fallback.delete(normUser, reqSession);
        if (redis == null) {
            return;
        }
        try {
            SessionMeta meta = readSessionMeta(normUser, reqSession);
            Set<String> keysToDelete = new LinkedHashSet<>(meta.keys());
            keysToDelete.add("agent_state");
            for (String stateEntryKey : keysToDelete) {
                redis.delete(stateKey(normUser, reqSession, stateEntryKey));
            }
            redis.delete(metaKey(normUser, reqSession));
            removeUserSession(normUser, reqSession);
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when deleting session (user={}): {}", normUser, ex.getMessage());
        }
    }

    @Override
    public void delete(String userId, String sessionId, String key) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        String reqSession = BoundedInMemoryAgentStateStore.requireSessionId(sessionId);
        String reqKey = BoundedInMemoryAgentStateStore.requireKey(key);

        fallback.delete(normUser, reqSession, reqKey);
        if (redis == null) {
            return;
        }
        try {
            redis.delete(stateKey(normUser, reqSession, reqKey));
            SessionMeta meta = readSessionMeta(normUser, reqSession);
            if (!meta.keys().isEmpty() && meta.keys().contains(reqKey)) {
                List<String> remaining = meta.keys().stream().filter(k -> !reqKey.equals(k)).toList();
                if (remaining.isEmpty()) {
                    redis.delete(metaKey(normUser, reqSession));
                    removeUserSession(normUser, reqSession);
                } else {
                    redis.opsForValue().set(metaKey(normUser, reqSession), codec.toJson(new SessionMeta(remaining)), ttl);
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when deleting single state key (user={}, key={}): {}",
                    normUser, reqKey, ex.getMessage());
        }
    }

    @Override
    public Set<String> listSessionIds(String userId) {
        String normUser = BoundedInMemoryAgentStateStore.normalizeUser(userId);
        Set<String> result = new HashSet<>(fallback.listSessionIds(normUser));
        if (redis == null) {
            return result;
        }
        try {
            result.addAll(readUserIndex(normUser));
        } catch (RuntimeException ex) {
            log.warn("Redis unavailable when listing sessions (user={}): {}", normUser, ex.getMessage());
        }
        return result;
    }

    String stateKey(String userId, String sessionId, String key) {
        return keyPrefix + "state:" + sanitizeSegment(userId) + ":" + sanitizeSegment(sessionId) + ":" + sanitizeSegment(key);
    }

    String metaKey(String userId, String sessionId) {
        return keyPrefix + "meta:" + sanitizeSegment(userId) + ":" + sanitizeSegment(sessionId);
    }

    String userIndexKey(String userId) {
        return keyPrefix + "uindex:" + sanitizeSegment(userId);
    }

    /**
     * 对 Key 分段做严格字符白名单校验，包含分隔符 `:` 或特殊字符时附带 SHA-256 指纹，彻底阻断键名注入。
     */
    public static String sanitizeSegment(String raw) {
        if (raw == null || raw.isBlank()) {
            return "__anon__";
        }
        String trimmed = raw.trim();
        if (SAFE_SEGMENT_PATTERN.matcher(trimmed).matches()) {
            return trimmed;
        }
        String cleanPrefix = trimmed.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleanPrefix.length() > 24) {
            cleanPrefix = cleanPrefix.substring(0, 24);
        }
        return cleanPrefix + "_" + sha256Prefix(trimmed);
    }

    private static String sha256Prefix(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void registerSessionKey(String userId, String sessionId, String key) {
        SessionMeta existing = readSessionMeta(userId, sessionId);
        if (existing.keys().contains(key)) {
            return;
        }
        List<String> updated = new ArrayList<>(existing.keys());
        updated.add(key);
        redis.opsForValue().set(metaKey(userId, sessionId), codec.toJson(new SessionMeta(updated)), ttl);
    }

    private SessionMeta readSessionMeta(String userId, String sessionId) {
        String raw = redis.opsForValue().get(metaKey(userId, sessionId));
        if (raw == null || raw.isBlank()) {
            return new SessionMeta(List.of());
        }
        try {
            SessionMeta parsed = codec.fromJson(raw, SessionMeta.class);
            return parsed == null || parsed.keys() == null ? new SessionMeta(List.of()) : parsed;
        } catch (RuntimeException ex) {
            return new SessionMeta(List.of());
        }
    }

    private void registerUserSession(String userId, String sessionId) {
        List<String> current = new ArrayList<>(readUserIndex(userId));
        current.remove(sessionId);
        current.add(sessionId);
        if (current.size() > MAX_USER_INDEX_SESSIONS) {
            current = new ArrayList<>(current.subList(current.size() - MAX_USER_INDEX_SESSIONS, current.size()));
        }
        redis.opsForValue().set(userIndexKey(userId), codec.toJson(new UserIndex(current)), ttl);
    }

    private void removeUserSession(String userId, String sessionId) {
        List<String> current = new ArrayList<>(readUserIndex(userId));
        if (!current.remove(sessionId)) {
            return;
        }
        if (current.isEmpty()) {
            redis.delete(userIndexKey(userId));
        } else {
            redis.opsForValue().set(userIndexKey(userId), codec.toJson(new UserIndex(current)), ttl);
        }
    }

    private List<String> readUserIndex(String userId) {
        String raw = redis.opsForValue().get(userIndexKey(userId));
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            UserIndex index = codec.fromJson(raw, UserIndex.class);
            return index == null || index.sessions() == null ? List.of() : index.sessions();
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static List<? extends State> sanitizeListIfMessages(List<? extends State> values) {
        if (values.isEmpty()) {
            return List.of();
        }
        if (values.getFirst() instanceof io.agentscope.core.message.Msg) {
            return AgentStateSanitizer.sanitizeMessages((List<io.agentscope.core.message.Msg>) values);
        }
        return values;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record SessionMeta(@JsonProperty("keys") List<String> keys) {
        @JsonCreator
        private SessionMeta(@JsonProperty("keys") List<String> keys) {
            this.keys = keys == null ? List.of() : List.copyOf(keys);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record UserIndex(@JsonProperty("sessions") List<String> sessions) {
        @JsonCreator
        private UserIndex(@JsonProperty("sessions") List<String> sessions) {
            this.sessions = sessions == null ? List.of() : List.copyOf(sessions);
        }
    }
}
