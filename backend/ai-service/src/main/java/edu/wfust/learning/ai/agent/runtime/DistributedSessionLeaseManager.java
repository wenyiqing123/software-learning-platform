package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AclSafeRedisAgentStateStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 生产 Redis 6/7 命令 ACL 兼容的分布式租约与单用户定长并发槽位配额管理器：
 * <ul>
 *     <li>单用户并发配额采用定长槽位键 {@code slp:as:quota:user:{userId}:slot:{0..N-1}} + atomic SET NX EX}；
 *         严禁 {@code INCR}/{@code DECR} 或非原子读改写；</li>
 *     <li>续跑锁（{@code slp:as:lease:run:{runId}}）与会话租约（{@code slp:as:lease:session:{userId}:{sessionId}}）
 *         同样仅使用 {@code GET}/{@code SET NX EX}/{@code SET EX}/{@code DEL}；</li>
 *     <li>续租与释放前强制核对 {@code ownerToken} 一致再执行 {@code SET EX}/{@code DEL}，绝不误删跨节点新接管租约；</li>
 *     <li>无 Redis 或连接异常时平滑降级为 {@link ReentrantLock} 保护的内存租约表（绝不在锁内执行 IO）。</li>
 * </ul>
 */
public class DistributedSessionLeaseManager {
    private static final Logger log = LoggerFactory.getLogger(DistributedSessionLeaseManager.class);

    public static final class LeaseHandle implements AutoCloseable {
        private final DistributedSessionLeaseManager manager;
        private final String key;
        private final String ownerToken;
        private final Duration ttl;
        private final boolean redisBacked;
        private volatile boolean released = false;

        private LeaseHandle(
                DistributedSessionLeaseManager manager,
                String key,
                String ownerToken,
                Duration ttl,
                boolean redisBacked
        ) {
            this.manager = manager;
            this.key = key;
            this.ownerToken = ownerToken;
            this.ttl = ttl;
            this.redisBacked = redisBacked;
        }

        public String key() {
            return key;
        }

        public String ownerToken() {
            return ownerToken;
        }

        public Duration ttl() {
            return ttl;
        }

        public boolean isRedisBacked() {
            return redisBacked;
        }

        public boolean renew() {
            if (released || manager == null) {
                return false;
            }
            return manager.renewLease(this);
        }

        public void release() {
            if (!released) {
                released = true;
                if (manager != null) {
                    manager.releaseLease(this);
                }
            }
        }

        @Override
        public void close() {
            release();
        }
    }

    private final StringRedisTemplate redis;
    private final AgentScopeProperties properties;
    private final Clock clock;
    private final ReentrantLock memoryLock = new ReentrantLock();
    private final Map<String, MemoryLease> memoryLeases = new HashMap<>();

    public DistributedSessionLeaseManager(StringRedisTemplate redis, AgentScopeProperties properties) {
        this(redis, properties, Clock.systemUTC());
    }

    public DistributedSessionLeaseManager(
            StringRedisTemplate redis,
            AgentScopeProperties properties,
            Clock clock
    ) {
        this.redis = redis;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public LeaseHandle acquireUserQuotaSlot(String userId, String runId) {
        String safeUser = AclSafeRedisAgentStateStore.sanitizeSegment(userId);
        int maxSlots = properties.getRuntime().getMaxActiveRunsPerUser();
        Duration ttl = properties.getRuntime().getLeaseTtl();
        String ownerToken = uniqueOwnerToken(runId);

        for (int slot = 0; slot < maxSlots; slot++) {
            String key = keyPrefix() + "quota:user:" + safeUser + ":slot:" + slot;
            AcquireResult acquired = tryAcquireKey(key, ownerToken, ttl);
            if (acquired.success()) {
                return new LeaseHandle(this, key, ownerToken, ttl, acquired.redisBacked());
            }
        }

        throw new BulkheadRejectedException(
                BulkheadDomain.INTERACTIVE_QA,
                "USER_CONCURRENCY_LIMIT",
                "当前并行的智能体任务已达个人上限（" + maxSlots + " 个），请等待当前回答完成或先暂停其中一项任务。",
                3
        );
    }

    public LeaseHandle acquireRunResumeLease(String runId, String ownerHint) {
        String safeRun = AclSafeRedisAgentStateStore.sanitizeSegment(runId);
        String key = keyPrefix() + "lease:run:" + safeRun;
        Duration ttl = properties.getRuntime().getLeaseTtl();
        String ownerToken = uniqueOwnerToken(ownerHint);
        AcquireResult res = tryAcquireKey(key, ownerToken, ttl);
        if (!res.success()) {
            throw new AiFailure(
                    HttpStatus.CONFLICT,
                    "RUN_RESUME_CONFLICT",
                    "该任务正在续跑或恢复执行中，请勿重复并发触发续跑。",
                    true
            );
        }
        return new LeaseHandle(this, key, ownerToken, ttl, res.redisBacked());
    }

    public LeaseHandle acquireSessionLease(String userId, String sessionId, String ownerHint) {
        if (sessionId == null || sessionId.isBlank()) {
            return null;
        }
        String safeUser = AclSafeRedisAgentStateStore.sanitizeSegment(userId);
        String safeSession = AclSafeRedisAgentStateStore.sanitizeSegment(sessionId);
        String key = keyPrefix() + "lease:session:" + safeUser + ":" + safeSession;
        Duration ttl = properties.getRuntime().getLeaseTtl();
        String ownerToken = uniqueOwnerToken(ownerHint);
        AcquireResult res = tryAcquireKey(key, ownerToken, ttl);
        if (!res.success()) {
            return null;
        }
        return new LeaseHandle(this, key, ownerToken, ttl, res.redisBacked());
    }

    public boolean renewLease(LeaseHandle handle) {
        if (handle == null || handle.key() == null) {
            return false;
        }
        if (handle.isRedisBacked() && useRedis()) {
            try {
                String current = redis.opsForValue().get(handle.key());
                if (!Objects.equals(current, handle.ownerToken())) {
                    return false;
                }
                redis.opsForValue().set(handle.key(), handle.ownerToken(), handle.ttl());
                return true;
            } catch (RuntimeException ex) {
                log.warn("Lease renew Redis failed for key={}: {}", handle.key(), ex.getMessage());
                return false;
            }
        }
        long now = clock.millis();
        memoryLock.lock();
        try {
            MemoryLease mem = memoryLeases.get(handle.key());
            if (mem == null || now >= mem.expiresAtEpochMs() || !Objects.equals(mem.ownerToken(), handle.ownerToken())) {
                return false;
            }
            memoryLeases.put(handle.key(), new MemoryLease(handle.ownerToken(), now + handle.ttl().toMillis()));
            return true;
        } finally {
            memoryLock.unlock();
        }
    }

    public void releaseLease(LeaseHandle handle) {
        if (handle == null || handle.key() == null) {
            return;
        }
        if (handle.isRedisBacked() && useRedis()) {
            try {
                String current = redis.opsForValue().get(handle.key());
                if (Objects.equals(current, handle.ownerToken())) {
                    redis.delete(handle.key());
                }
            } catch (RuntimeException ex) {
                log.warn("Lease release Redis failed for key={}: {}", handle.key(), ex.getMessage());
            }
            return;
        }
        memoryLock.lock();
        try {
            MemoryLease mem = memoryLeases.get(handle.key());
            if (mem != null && Objects.equals(mem.ownerToken(), handle.ownerToken())) {
                memoryLeases.remove(handle.key());
            }
        } finally {
            memoryLock.unlock();
        }
    }

    private AcquireResult tryAcquireKey(String key, String ownerToken, Duration ttl) {
        if (useRedis()) {
            try {
                Boolean ok = redis.opsForValue().setIfAbsent(key, ownerToken, ttl);
                return new AcquireResult(Boolean.TRUE.equals(ok), true);
            } catch (RuntimeException ex) {
                log.warn("Lease acquire Redis failed for key={}, falling back to memory: {}", key, ex.getMessage());
            }
        }
        long now = clock.millis();
        long expiresAt = now + Math.max(1000L, ttl.toMillis());
        memoryLock.lock();
        try {
            MemoryLease existing = memoryLeases.get(key);
            if (existing != null && now < existing.expiresAtEpochMs()) {
                return new AcquireResult(false, false);
            }
            memoryLeases.put(key, new MemoryLease(ownerToken, expiresAt));
            return new AcquireResult(true, false);
        } finally {
            memoryLock.unlock();
        }
    }

    private boolean useRedis() {
        return redis != null && !"memory".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String keyPrefix() {
        String prefix = properties.getSession().getKeyPrefix();
        if (prefix == null || prefix.isBlank() || !prefix.startsWith("slp:")) {
            return "slp:as:";
        }
        return prefix.endsWith(":") ? prefix : prefix + ":";
    }

    private static String uniqueOwnerToken(String hint) {
        String cleanHint = (hint == null || hint.isBlank()) ? "node" : AclSafeRedisAgentStateStore.sanitizeSegment(hint);
        return cleanHint + ":" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    }

    private record AcquireResult(boolean success, boolean redisBacked) {
    }

    private record MemoryLease(String ownerToken, long expiresAtEpochMs) {
    }
}
