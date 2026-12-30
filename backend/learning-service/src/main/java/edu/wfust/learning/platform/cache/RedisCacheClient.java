package edu.wfust.learning.platform.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * 统一封装 Redis 缓存读写、防雪崩 TTL 抖动、版本号 O(1) 逻辑失效与分布式租约锁。
 * 所有操作严格仅依赖 +get / +set / +del 基础指令，满足生产 ACL 最小权限策略；
 * 当 Redis 不可用或未配置时自动静默降级并记录告警日志，绝不阻断核心数据库事务。
 */
@Component
public class RedisCacheClient {
    private static final Logger log = LoggerFactory.getLogger(RedisCacheClient.class);
    private static final Duration VERSION_TTL = Duration.ofHours(24);
    private static final int L1_MAX_ENTRIES = 512;
    private static final long L1_TTL_MILLIS = 5_000L;

    private record L1Entry(String value, long expiresAtMillis) {
        boolean expired(long now) { return now >= expiresAtMillis; }
    }

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;
    private final boolean l1Enabled;
    private final ConcurrentHashMap<String, L1Entry> l1Cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<Object>> inFlightLoads = new ConcurrentHashMap<>();

    @Autowired
    public RedisCacheClient(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper json,
            @Value("${slp.cache.enabled:true}") boolean enabled,
            @Value("${slp.cache.l1-enabled:true}") boolean l1Enabled) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), json, enabled, l1Enabled);
    }

    public RedisCacheClient(StringRedisTemplate redis, ObjectMapper json, boolean enabled) {
        this(redis, json, enabled, true);
    }

    public RedisCacheClient(StringRedisTemplate redis, ObjectMapper json, boolean enabled, boolean l1Enabled) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
        this.l1Enabled = l1Enabled;
    }

    public boolean isAvailable() {
        return enabled && redis != null;
    }

    private String readL1(String key) {
        if (!l1Enabled || key == null) {
            return null;
        }
        L1Entry entry = l1Cache.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expired(System.currentTimeMillis())) {
            l1Cache.remove(key, entry);
            return null;
        }
        return entry.value();
    }

    private void putL1(String key, String value) {
        if (!l1Enabled || key == null || value == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (l1Cache.size() >= L1_MAX_ENTRIES) {
            l1Cache.entrySet().removeIf(e -> e.getValue().expired(now));
            if (l1Cache.size() >= L1_MAX_ENTRIES) {
                var it = l1Cache.keySet().iterator();
                if (it.hasNext()) {
                    l1Cache.remove(it.next());
                }
            }
        }
        l1Cache.put(key, new L1Entry(value, now + L1_TTL_MILLIS));
    }

    private void evictL1(String key) {
        if (key != null) {
            l1Cache.remove(key);
        }
    }

    /**
     * 读穿 + SingleFlight 并发回源合并（同一热点 Key 瞬时未命中时仅放行 1 个线程执行 loader）。
     */
    @SuppressWarnings("unchecked")
    public <T> T getOrLoad(String key, Class<T> type, Duration ttl, Supplier<T> loader) {
        if (key != null && isAvailable()) {
            Optional<T> hit = get(key, type);
            if (hit.isPresent()) {
                return hit.get();
            }
        }
        return singleFlightLoad(key, () -> loader.get(), value -> {
            if (key != null && value != null) {
                set(key, value, ttl);
            }
        });
    }

    public <T> T getOrLoad(String key, TypeReference<T> type, Duration ttl, Supplier<T> loader) {
        if (key != null && isAvailable()) {
            Optional<T> hit = get(key, type);
            if (hit.isPresent()) {
                return hit.get();
            }
        }
        return singleFlightLoad(key, loader, value -> {
            if (key != null && value != null) {
                set(key, value, ttl);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private <T> T singleFlightLoad(String key, Supplier<T> loader, java.util.function.Consumer<T> cacheWriter) {
        if (key == null || key.isBlank()) {
            return loader.get();
        }
        CompletableFuture<Object> created = new CompletableFuture<>();
        CompletableFuture<Object> existing = inFlightLoads.putIfAbsent(key, created);
        if (existing != null) {
            try {
                return (T) existing.join();
            } catch (java.util.concurrent.CompletionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof RuntimeException re) throw re;
                if (cause instanceof Error err) throw err;
                throw ex;
            }
        }
        try {
            T loaded = loader.get();
            if (loaded != null) {
                cacheWriter.accept(loaded);
            }
            created.complete(loaded);
            return loaded;
        } catch (Throwable ex) {
            created.completeExceptionally(ex);
            throw ex;
        } finally {
            inFlightLoads.remove(key, created);
        }
    }

    public <T> Optional<T> get(String key, Class<T> type) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(json.readValue(raw.get(), type));
        } catch (RuntimeException ex) {
            log.warn("Invalid cached JSON cleared for key={}: {}", key, ex.getMessage());
            delete(key);
            return Optional.empty();
        }
    }

    public <T> Optional<T> get(String key, TypeReference<T> type) {
        Optional<String> raw = getString(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(json.readValue(raw.get(), type));
        } catch (RuntimeException ex) {
            log.warn("Invalid cached JSON cleared for key={}: {}", key, ex.getMessage());
            delete(key);
            return Optional.empty();
        }
    }

    public void set(String key, Object value, Duration baseTtl) {
        if (!isAvailable() || key == null || value == null || baseTtl == null || baseTtl.isZero() || baseTtl.isNegative()) {
            return;
        }
        try {
            String payload = json.writeValueAsString(value);
            putL1(key, payload);
            var ops = redis.opsForValue();
            if (ops != null) {
                ops.set(key, payload, withJitter(baseTtl));
            }
        } catch (RuntimeException ex) {
            log.warn("Redis cache write skipped for key={}: {}", key, ex.getMessage());
        }
    }

    public record StringReadResult(boolean unavailable, String value) { }

    public Optional<String> getString(String key) {
        return Optional.ofNullable(readStringStatus(key).value());
    }

    public StringReadResult readStringStatus(String key) {
        if (!isAvailable() || key == null) {
            return new StringReadResult(false, null);
        }
        String l1Hit = readL1(key);
        if (l1Hit != null) {
            return new StringReadResult(false, l1Hit);
        }
        try {
            var ops = redis.opsForValue();
            if (ops == null) {
                return new StringReadResult(false, null);
            }
            String value = ops.get(key);
            if (value != null) {
                putL1(key, value);
            }
            return new StringReadResult(false, value);
        } catch (RuntimeException ex) {
            log.warn("Redis get failed for key={}: {}", key, ex.getMessage());
            return new StringReadResult(true, null);
        }
    }

    public void setString(String key, String value, Duration ttl) {
        if (!isAvailable() || key == null || value == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        putL1(key, value);
        try {
            var ops = redis.opsForValue();
            if (ops != null) {
                ops.set(key, value, ttl);
            }
        } catch (RuntimeException ex) {
            log.warn("Redis set failed for key={}: {}", key, ex.getMessage());
        }
    }

    public void delete(String... keys) {
        if (!isAvailable() || keys == null || keys.length == 0) {
            return;
        }
        for (String key : keys) {
            if (key == null || key.isBlank()) {
                continue;
            }
            evictL1(key);
            try {
                redis.delete(key);
            } catch (RuntimeException ex) {
                log.warn("Redis delete failed for key={}: {}", key, ex.getMessage());
            }
        }
    }

    public String currentVersion(String versionKey) {
        return getString(versionKey)
                .filter(v -> !v.isBlank())
                .orElse("v0");
    }

    public void bumpVersion(String versionKey) {
        if (!isAvailable() || versionKey == null) {
            return;
        }
        String next = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        setString(versionKey, next, VERSION_TTL);
    }

    public boolean tryLock(String key, String ownerToken, Duration lease) {
        if (!isAvailable() || key == null || ownerToken == null || lease == null || lease.isZero() || lease.isNegative()) {
            return true;
        }
        try {
            var ops = redis.opsForValue();
            if (ops == null) {
                return true;
            }
            Boolean acquired = ops.setIfAbsent(key, ownerToken, lease);
            return Boolean.TRUE.equals(acquired);
        } catch (RuntimeException ex) {
            // Redis 故障或不可用时降级放行，确保 Outbox 补偿任务不会因锁服务抖动停摆
            log.warn("Redis lock unavailable for key={}, falling back to local execution: {}", key, ex.getMessage());
            return true;
        }
    }

    public void unlock(String key, String ownerToken) {
        if (!isAvailable() || key == null || ownerToken == null) {
            return;
        }
        try {
            var ops = redis.opsForValue();
            if (ops == null) {
                return;
            }
            String currentOwner = ops.get(key);
            if (ownerToken.equals(currentOwner)) {
                redis.delete(key);
            }
        } catch (RuntimeException ex) {
            log.warn("Redis unlock failed for key={}: {}", key, ex.getMessage());
        }
    }

    public void runAfterCommit(Runnable action) {
        if (action == null) {
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    private static Duration withJitter(Duration baseTtl) {
        long millis = baseTtl.toMillis();
        if (millis <= 10_000L) {
            return baseTtl;
        }
        long extraMax = Math.max(1L, millis / 10L);
        long jitter = ThreadLocalRandom.current().nextLong(extraMax + 1L);
        return Duration.ofMillis(millis + jitter);
    }
}
