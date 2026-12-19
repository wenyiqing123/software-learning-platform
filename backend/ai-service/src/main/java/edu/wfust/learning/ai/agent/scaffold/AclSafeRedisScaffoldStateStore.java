package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldSessionState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 严格遵循生产 Redis 单键 ACL 白名单（仅 GET / SET EX / DEL）的元认知支架会话状态存储。
 * 无 Redis 或 Redis 瞬时异常时自动降级为 ReentrantLock 保护的有界 LRU 内存存储（避免虚拟线程 Pinning）。
 */
@Component
public class AclSafeRedisScaffoldStateStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisScaffoldStateStore.class);
    static final Duration STATE_TTL = Duration.ofHours(24);
    private static final int MAX_MEMORY_ENTRIES = 1_000;

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ReentrantLock memLock = new ReentrantLock();
    private final Map<String, ScaffoldSessionState> memoryFallback = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ScaffoldSessionState> eldest) {
            return size() > MAX_MEMORY_ENTRIES;
        }
    };

    public AclSafeRedisScaffoldStateStore() {
        this(new AgentScopeProperties(), (StringRedisTemplate) null);
    }

    public AclSafeRedisScaffoldStateStore(AgentScopeProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redisTemplate = redisTemplate;
    }

    @Autowired
    public AclSafeRedisScaffoldStateStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        this(properties, redisProvider == null ? null : redisProvider.getIfAvailable());
    }

    public Optional<ScaffoldSessionState> load(String userId, String sessionId) {
        if (!isValidScope(userId, sessionId)) {
            return Optional.empty();
        }
        String key = redisKey(userId, sessionId);
        if (useRedis()) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    return Optional.ofNullable(jsonMapper.readValue(raw, ScaffoldSessionState.class));
                }
            } catch (Exception ex) {
                log.debug("Scaffold Redis GET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            return Optional.ofNullable(memoryFallback.get(key));
        } finally {
            memLock.unlock();
        }
    }

    public void save(String userId, String sessionId, ScaffoldSessionState state) {
        if (!isValidScope(userId, sessionId) || state == null) {
            return;
        }
        String key = redisKey(userId, sessionId);
        if (useRedis()) {
            try {
                String raw = jsonMapper.writeValueAsString(state);
                redisTemplate.opsForValue().set(key, raw, STATE_TTL);
                return;
            } catch (Exception ex) {
                log.debug("Scaffold Redis SET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            memoryFallback.put(key, state);
        } finally {
            memLock.unlock();
        }
    }

    public void delete(String userId, String sessionId) {
        if (!isValidScope(userId, sessionId)) {
            return;
        }
        String key = redisKey(userId, sessionId);
        if (useRedis()) {
            try {
                redisTemplate.delete(key);
            } catch (Exception ex) {
                log.debug("Scaffold Redis DEL failed (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            memoryFallback.remove(key);
        } finally {
            memLock.unlock();
        }
    }

    String redisKey(String userId, String sessionId) {
        String prefix = properties.getSession() == null ? "slp:as:" : properties.getSession().getKeyPrefix();
        if (prefix == null || prefix.isBlank()) {
            prefix = "slp:as:";
        }
        return prefix + "ams:" + sanitizeSegment(userId) + ":" + sanitizeSegment(sessionId);
    }

    private boolean useRedis() {
        return redisTemplate != null
                && properties.getSession() != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private static boolean isValidScope(String userId, String sessionId) {
        return userId != null && !userId.isBlank() && !"anonymous".equalsIgnoreCase(userId.trim())
                && sessionId != null && !sessionId.isBlank();
    }

    private static String sanitizeSegment(String raw) {
        return raw.trim().replaceAll("[^a-zA-Z0-9_.:-]", "_");
    }
}
