package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.core.type.TypeReference;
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
import java.util.List;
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
    static final Duration FEYNMAN_GAP_TTL = Duration.ofHours(2);
    private static final int MAX_MEMORY_ENTRIES = 1_000;
    private static final int MAX_FEYNMAN_GAPS = 4;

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
    private final Map<String, List<String>> feynmanGapFallback = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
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

    /**
     * 跨模块保存近期费曼自检或 PMS 微反思暴露的未覆盖三元组键（严格单键 SET EX / DEL）。
     */
    public void saveRecentFeynmanGaps(String userId, String topic, List<String> missingTripleKeys) {
        if (!isValidUser(userId)) {
            return;
        }
        List<String> cleaned = missingTripleKeys == null ? List.of() : missingTripleKeys.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .distinct()
                .limit(MAX_FEYNMAN_GAPS)
                .toList();
        String key = feynmanGapKey(userId);
        if (cleaned.isEmpty()) {
            if (useRedis()) {
                try {
                    redisTemplate.delete(key);
                } catch (Exception ex) {
                    log.debug("Feynman gap Redis DEL failed (key={}): {}", key, ex.getMessage());
                }
            }
            memLock.lock();
            try {
                feynmanGapFallback.remove(key);
            } finally {
                memLock.unlock();
            }
            return;
        }
        if (useRedis()) {
            try {
                String raw = jsonMapper.writeValueAsString(cleaned);
                redisTemplate.opsForValue().set(key, raw, FEYNMAN_GAP_TTL);
                return;
            } catch (Exception ex) {
                log.debug("Feynman gap Redis SET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            feynmanGapFallback.put(key, cleaned);
        } finally {
            memLock.unlock();
        }
    }

    public List<String> loadRecentFeynmanGaps(String userId) {
        if (!isValidUser(userId)) {
            return List.of();
        }
        String key = feynmanGapKey(userId);
        if (useRedis()) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    List<String> parsed = jsonMapper.readValue(raw, new TypeReference<List<String>>() {});
                    return parsed == null ? List.of() : List.copyOf(parsed);
                }
            } catch (Exception ex) {
                log.debug("Feynman gap Redis GET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            List<String> mem = feynmanGapFallback.get(key);
            return mem == null ? List.of() : List.copyOf(mem);
        } finally {
            memLock.unlock();
        }
    }

    String redisKey(String userId, String sessionId) {
        return resolvedKeyPrefix() + "ams:" + sanitizeSegment(userId) + ":" + sanitizeSegment(sessionId);
    }

    String feynmanGapKey(String userId) {
        return resolvedKeyPrefix() + "ams:feynman-gap:" + sanitizeSegment(userId);
    }

    private String resolvedKeyPrefix() {
        String prefix = properties.getSession() == null ? "slp:as:" : properties.getSession().getKeyPrefix();
        return (prefix == null || prefix.isBlank()) ? "slp:as:" : prefix;
    }

    private boolean useRedis() {
        return redisTemplate != null
                && properties.getSession() != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private static boolean isValidUser(String userId) {
        return userId != null && !userId.isBlank()
                && !"anonymous".equalsIgnoreCase(userId.trim())
                && !"__anon__".equalsIgnoreCase(userId.trim());
    }

    private static boolean isValidScope(String userId, String sessionId) {
        return isValidUser(userId) && sessionId != null && !sessionId.isBlank();
    }

    private static String sanitizeSegment(String raw) {
        return raw.trim().replaceAll("[^a-zA-Z0-9_.:-]", "_");
    }
}
