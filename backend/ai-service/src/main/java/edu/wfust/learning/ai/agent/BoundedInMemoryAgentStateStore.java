package edu.wfust.learning.ai.agent;

import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import io.agentscope.core.util.JsonCodec;
import io.agentscope.core.util.JsonUtils;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 带 TTL 过期与有界 LRU 淘汰的内存态 AgentStateStore：
 * - 既是 agentscope.session.store=memory 的主存储，也是 Redis 运行期故障时的安全降级兜底；
 * - 存储前对 AgentState 执行脱敏与字节预算裁剪。
 */
public final class BoundedInMemoryAgentStateStore implements AgentStateStore {
    private static final String ANON_USER = "__anon__";

    private final long ttlMillis;
    private final int maxEntryBytes;
    private final int maxSessions;
    private final JsonCodec codec = JsonUtils.getJsonCodec();
    private final LinkedHashMap<String, SessionBucket> buckets;

    public BoundedInMemoryAgentStateStore() {
        this(Duration.ofHours(24), 131072, 512);
    }

    public BoundedInMemoryAgentStateStore(Duration ttl, int maxEntryBytes, int maxSessions) {
        this.ttlMillis = ttl == null || ttl.toMillis() < 1000L ? Duration.ofHours(24).toMillis() : ttl.toMillis();
        this.maxEntryBytes = Math.max(4096, maxEntryBytes);
        this.maxSessions = Math.max(16, maxSessions);
        this.buckets = new LinkedHashMap<>(64, 0.75f, true);
    }

    @Override
    public synchronized void save(String userId, String sessionId, String key, State value) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        String reqKey = requireKey(key);
        Objects.requireNonNull(value, "state value must not be null");

        purgeExpiredLocked();
        String slot = slotKey(normUser, reqSession);
        SessionBucket bucket = buckets.get(slot);
        if (bucket == null) {
            evictIfFullLocked();
            bucket = new SessionBucket(normUser, reqSession);
            buckets.put(slot, bucket);
        }
        State stored = value instanceof AgentState agentState
                ? AgentStateSanitizer.sanitizeState(agentState, maxEntryBytes)
                : value;
        bucket.expiresAtMs = System.currentTimeMillis() + ttlMillis;
        bucket.singleStates.put(reqKey, codec.toJson(stored));
    }

    @Override
    public synchronized void save(String userId, String sessionId, String key, List<? extends State> values) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        String reqKey = requireKey(key);
        Objects.requireNonNull(values, "values must not be null");

        purgeExpiredLocked();
        String slot = slotKey(normUser, reqSession);
        SessionBucket bucket = buckets.get(slot);
        if (bucket == null) {
            evictIfFullLocked();
            bucket = new SessionBucket(normUser, reqSession);
            buckets.put(slot, bucket);
        }
        bucket.expiresAtMs = System.currentTimeMillis() + ttlMillis;
        bucket.listStates.put(reqKey, codec.toJson(values));
    }

    @Override
    public synchronized <T extends State> Optional<T> get(String userId, String sessionId, String key, Class<T> type) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        String reqKey = requireKey(key);

        purgeExpiredLocked();
        SessionBucket bucket = buckets.get(slotKey(normUser, reqSession));
        if (bucket == null) {
            return Optional.empty();
        }
        String raw = bucket.singleStates.get(reqKey);
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(codec.fromJson(raw, type));
    }

    @Override
    public synchronized <T extends State> List<T> getList(String userId, String sessionId, String key, Class<T> itemType) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        String reqKey = requireKey(key);

        purgeExpiredLocked();
        SessionBucket bucket = buckets.get(slotKey(normUser, reqSession));
        if (bucket == null) {
            return List.of();
        }
        String raw = bucket.listStates.get(reqKey);
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Object> rawList = codec.fromJson(raw, new com.fasterxml.jackson.core.type.TypeReference<List<Object>>() {});
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }
        return rawList.stream()
                .map(item -> codec.convertValue(item, itemType))
                .toList();
    }

    @Override
    public synchronized boolean exists(String userId, String sessionId) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        purgeExpiredLocked();
        return buckets.containsKey(slotKey(normUser, reqSession));
    }

    @Override
    public synchronized void delete(String userId, String sessionId) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        buckets.remove(slotKey(normUser, reqSession));
    }

    @Override
    public synchronized void delete(String userId, String sessionId, String key) {
        String normUser = normalizeUser(userId);
        String reqSession = requireSessionId(sessionId);
        String reqKey = requireKey(key);
        SessionBucket bucket = buckets.get(slotKey(normUser, reqSession));
        if (bucket != null) {
            bucket.singleStates.remove(reqKey);
            bucket.listStates.remove(reqKey);
            if (bucket.singleStates.isEmpty() && bucket.listStates.isEmpty()) {
                buckets.remove(slotKey(normUser, reqSession));
            }
        }
    }

    @Override
    public synchronized Set<String> listSessionIds(String userId) {
        String normUser = normalizeUser(userId);
        purgeExpiredLocked();
        Set<String> result = new HashSet<>();
        for (SessionBucket bucket : buckets.values()) {
            if (normUser.equals(bucket.userId)) {
                result.add(bucket.sessionId);
            }
        }
        return result;
    }

    public synchronized int size() {
        purgeExpiredLocked();
        return buckets.size();
    }

    private void purgeExpiredLocked() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, SessionBucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().expiresAtMs <= now) {
                it.remove();
            }
        }
    }

    private void evictIfFullLocked() {
        while (buckets.size() >= maxSessions) {
            Iterator<Map.Entry<String, SessionBucket>> it = buckets.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            it.next();
            it.remove();
        }
    }

    private static String slotKey(String userId, String sessionId) {
        return userId + "\u0000" + sessionId;
    }

    static String normalizeUser(String userId) {
        return (userId == null || userId.isBlank() || ANON_USER.equals(userId.trim()))
                ? ANON_USER
                : userId.trim();
    }

    static String requireSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be null or blank");
        }
        return sessionId.trim();
    }

    static String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("state key must not be null or blank");
        }
        return key.trim();
    }

    private static final class SessionBucket {
        final String userId;
        final String sessionId;
        final Map<String, String> singleStates = new ConcurrentHashMap<>();
        final Map<String, String> listStates = new ConcurrentHashMap<>();
        volatile long expiresAtMs;

        SessionBucket(String userId, String sessionId) {
            this.userId = userId;
            this.sessionId = sessionId;
        }
    }
}
