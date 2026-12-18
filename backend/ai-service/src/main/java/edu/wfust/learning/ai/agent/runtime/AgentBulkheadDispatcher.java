package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentObservabilityModels.BulkheadDomainStat;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.AgentScopeProperties.Bulkhead;
import edu.wfust.learning.ai.agent.AgentScopeProperties.DomainConfig;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 四域舱壁（Bulkhead）资源隔离与 JDK 21 虚拟线程异步背压调度器：
 * <ul>
 *     <li>将 {@code INTERACTIVE_QA}、{@code TOOL_FANOUT}、{@code PPT_PIPELINE}、{@code COMPARE_EXPERIMENT} 严格隔离；</li>
 *     <li>使用公平 {@link Semaphore} + 轻量 {@link ReentrantLock} 统计，绝不在 {@code synchronized} 内阻塞等待以防虚拟线程 Pinning；</li>
 *     <li>超出并发配额且等待队列满载或超时时立即快速失败，抛出 {@link BulkheadRejectedException}（映射 HTTP 429 + Retry-After）。</li>
 * </ul>
 */
public class AgentBulkheadDispatcher implements DisposableBean {

    public final class Permit implements AutoCloseable {
        private final DomainBucket bucket;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Permit(DomainBucket bucket) {
            this.bucket = bucket;
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                bucket.activeCount.decrementAndGet();
                bucket.semaphore.release();
            }
        }

        @Override
        public void close() {
            release();
        }
    }

    private final Map<BulkheadDomain, DomainBucket> buckets = new EnumMap<>(BulkheadDomain.class);
    private final ExecutorService virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public AgentBulkheadDispatcher(AgentScopeProperties properties) {
        Bulkhead bulkhead = properties == null ? new Bulkhead() : properties.getRuntime().getBulkhead();
        buckets.put(BulkheadDomain.INTERACTIVE_QA, new DomainBucket(BulkheadDomain.INTERACTIVE_QA, bulkhead.getInteractiveQa()));
        buckets.put(BulkheadDomain.TOOL_FANOUT, new DomainBucket(BulkheadDomain.TOOL_FANOUT, bulkhead.getToolFanout()));
        buckets.put(BulkheadDomain.PPT_PIPELINE, new DomainBucket(BulkheadDomain.PPT_PIPELINE, bulkhead.getPptPipeline()));
        buckets.put(BulkheadDomain.COMPARE_EXPERIMENT, new DomainBucket(BulkheadDomain.COMPARE_EXPERIMENT, bulkhead.getCompareExperiment()));
    }

    public Permit acquire(BulkheadDomain domain) {
        BulkheadDomain target = domain == null ? BulkheadDomain.INTERACTIVE_QA : domain;
        DomainBucket bucket = buckets.get(target);
        if (bucket.semaphore.tryAcquire()) {
            bucket.acceptedCount.incrementAndGet();
            bucket.activeCount.incrementAndGet();
            bucket.recordWaitMs(0L);
            return new Permit(bucket);
        }

        int waiters = bucket.waiterCount.incrementAndGet();
        if (waiters > bucket.config.getMaxQueueWaiters()) {
            bucket.waiterCount.decrementAndGet();
            bucket.rejectedCount.incrementAndGet();
            throw rejectedException(bucket, "当前通道队列已满");
        }

        long startNanos = System.nanoTime();
        boolean acquired = false;
        try {
            acquired = bucket.semaphore.tryAcquire(bucket.config.getAcquireTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            bucket.rejectedCount.incrementAndGet();
            throw rejectedException(bucket, "调度等待被中断");
        } finally {
            bucket.waiterCount.decrementAndGet();
        }

        if (!acquired) {
            bucket.rejectedCount.incrementAndGet();
            throw rejectedException(bucket, "等待并发配额超时");
        }

        long waitMs = Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
        bucket.acceptedCount.incrementAndGet();
        bucket.activeCount.incrementAndGet();
        bucket.recordWaitMs(waitMs);
        return new Permit(bucket);
    }

    public <T> T executeBlocking(BulkheadDomain domain, Supplier<T> action) {
        try (Permit ignored = acquire(domain)) {
            return action.get();
        }
    }

    public <T> CompletableFuture<T> submitVirtual(BulkheadDomain domain, Callable<T> task) {
        Map<String, String> capturedMdc = MDC.getCopyOfContextMap();
        CompletableFuture<T> future = new CompletableFuture<>();
        virtualExecutor.execute(() -> {
            Map<String, String> prevMdc = MDC.getCopyOfContextMap();
            try {
                if (capturedMdc != null) {
                    MDC.setContextMap(capturedMdc);
                } else {
                    MDC.clear();
                }
                try (Permit ignored = acquire(domain)) {
                    future.complete(task.call());
                }
            } catch (Throwable ex) {
                future.completeExceptionally(ex);
            } finally {
                if (prevMdc != null) {
                    MDC.setContextMap(prevMdc);
                } else {
                    MDC.clear();
                }
            }
        });
        return future;
    }

    public List<BulkheadDomainStat> snapshotStats() {
        List<BulkheadDomainStat> stats = new ArrayList<>(BulkheadDomain.values().length);
        for (BulkheadDomain domain : BulkheadDomain.values()) {
            DomainBucket bucket = buckets.get(domain);
            if (bucket != null) {
                stats.add(bucket.toStat());
            }
        }
        return List.copyOf(stats);
    }

    public BulkheadDomainStat statFor(BulkheadDomain domain) {
        DomainBucket bucket = buckets.get(domain);
        return bucket == null ? null : bucket.toStat();
    }

    @Override
    public void destroy() {
        virtualExecutor.shutdownNow();
    }

    private static BulkheadRejectedException rejectedException(DomainBucket bucket, String reason) {
        int retryAfter = bucket.config.getRetryAfterSeconds();
        return new BulkheadRejectedException(
                bucket.domain,
                "BULKHEAD_SATURATED_" + bucket.domain.name(),
                "「" + bucket.domain.displayLabel() + "」高并发负载保护触发（" + reason + "），请 "
                        + retryAfter + " 秒后重试。",
                retryAfter
        );
    }

    private static final class DomainBucket {
        private static final int SAMPLE_WINDOW = 128;

        private final BulkheadDomain domain;
        private final DomainConfig config;
        private final Semaphore semaphore;
        private final AtomicInteger activeCount = new AtomicInteger(0);
        private final AtomicInteger waiterCount = new AtomicInteger(0);
        private final AtomicLong acceptedCount = new AtomicLong(0L);
        private final AtomicLong rejectedCount = new AtomicLong(0L);
        private final ReentrantLock statsLock = new ReentrantLock();
        private final long[] waitSamples = new long[SAMPLE_WINDOW];
        private int sampleCursor = 0;
        private int sampleCount = 0;

        private DomainBucket(BulkheadDomain domain, DomainConfig config) {
            this.domain = domain;
            this.config = config == null ? new DomainConfig() : config;
            this.semaphore = new Semaphore(this.config.getMaxConcurrent(), true);
        }

        private void recordWaitMs(long waitMs) {
            statsLock.lock();
            try {
                waitSamples[sampleCursor] = Math.max(0L, waitMs);
                sampleCursor = (sampleCursor + 1) % SAMPLE_WINDOW;
                if (sampleCount < SAMPLE_WINDOW) {
                    sampleCount++;
                }
            } finally {
                statsLock.unlock();
            }
        }

        private long p95WaitMs() {
            long[] snapshot;
            statsLock.lock();
            try {
                if (sampleCount == 0) {
                    return 0L;
                }
                snapshot = Arrays.copyOf(waitSamples, sampleCount);
            } finally {
                statsLock.unlock();
            }
            Arrays.sort(snapshot);
            int idx = (int) Math.ceil(0.95 * snapshot.length) - 1;
            return snapshot[Math.max(0, Math.min(snapshot.length - 1, idx))];
        }

        private BulkheadDomainStat toStat() {
            return new BulkheadDomainStat(
                    domain.name(),
                    domain.displayLabel(),
                    config.getMaxConcurrent(),
                    Math.max(0, activeCount.get()),
                    Math.max(0, waiterCount.get()),
                    acceptedCount.get(),
                    rejectedCount.get(),
                    p95WaitMs()
            );
        }
    }
}
