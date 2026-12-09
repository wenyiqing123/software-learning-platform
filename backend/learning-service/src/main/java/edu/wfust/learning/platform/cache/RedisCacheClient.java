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
import java.util.concurrent.ThreadLocalRandom;

/**
 * 统一封装 Redis 缓存读写、防雪崩 TTL 抖动、版本号 O(1) 逻辑失效与分布式租约锁。
 * 所有操作严格仅依赖 +get / +set / +del 基础指令，满足生产 ACL 最小权限策略；
 * 当 Redis 不可用或未配置时自动静默降级并记录告警日志，绝不阻断核心数据库事务。
 */
@Component
public class RedisCacheClient {
    private static final Logger log = LoggerFactory.getLogger(RedisCacheClient.class);
    private static final Duration VERSION_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;

    @Autowired
    public RedisCacheClient(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper json,
            @Value("${slp.cache.enabled:true}") boolean enabled) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), json, enabled);
    }

    public RedisCacheClient(StringRedisTemplate redis, ObjectMapper json, boolean enabled) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
    }

    public boolean isAvailable() {
        return enabled && redis != null;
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
        try {
            var ops = redis.opsForValue();
            if (ops == null) {
                return new StringReadResult(false, null);
            }
            return new StringReadResult(false, ops.get(key));
        } catch (RuntimeException ex) {
            log.warn("Redis get failed for key={}: {}", key, ex.getMessage());
            return new StringReadResult(true, null);
        }
    }

    public void setString(String key, String value, Duration ttl) {
        if (!isAvailable() || key == null || value == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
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
