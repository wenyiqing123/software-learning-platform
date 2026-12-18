package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentObservabilityModels.BulkheadDomainStat;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.AgentScopeProperties.Bulkhead;
import edu.wfust.learning.ai.agent.AgentScopeProperties.DomainConfig;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher.Permit;
import edu.wfust.learning.ai.agent.runtime.DistributedSessionLeaseManager.LeaseHandle;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentBulkheadConcurrencyTest {

    @Test
    void highConcurrencyVirtualThreadsIsolateDomainsFastFailAt429AndLeakZeroPermits() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        Bulkhead bulkhead = props.getRuntime().getBulkhead();
        bulkhead.setInteractiveQa(new DomainConfig(16, 128, 3000L, 2));
        bulkhead.setToolFanout(new DomainConfig(24, 96, 2000L, 2));
        bulkhead.setPptPipeline(new DomainConfig(2, 2, 120L, 5));
        bulkhead.setCompareExperiment(new DomainConfig(2, 2, 120L, 5));

        AgentBulkheadDispatcher dispatcher = new AgentBulkheadDispatcher(props);
        try {
            // 1. 故意打满重型 PPT_PIPELINE (2) 与 COMPARE_EXPERIMENT (2)
            CountDownLatch heavyHoldLatch = new CountDownLatch(4);
            CountDownLatch releaseHeavyLatch = new CountDownLatch(1);
            List<CompletableFuture<String>> heavyFutures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                heavyFutures.add(dispatcher.submitVirtual(BulkheadDomain.PPT_PIPELINE, () -> {
                    heavyHoldLatch.countDown();
                    releaseHeavyLatch.await(3, TimeUnit.SECONDS);
                    return "ppt-done";
                }));
                heavyFutures.add(dispatcher.submitVirtual(BulkheadDomain.COMPARE_EXPERIMENT, () -> {
                    heavyHoldLatch.countDown();
                    releaseHeavyLatch.await(3, TimeUnit.SECONDS);
                    return "compare-done";
                }));
            }
            assertThat(heavyHoldLatch.await(3, TimeUnit.SECONDS)).isTrue();

            // 2. 向已满载的 PPT_PIPELINE 与 COMPARE_EXPERIMENT 并发轰炸，应快速触发 429 BulkheadRejectedException
            AtomicInteger heavyRejected = new AtomicInteger(0);
            List<CompletableFuture<Void>> overflowFutures = new ArrayList<>();
            long overflowStartNanos = System.nanoTime();
            for (int i = 0; i < 24; i++) {
                BulkheadDomain target = (i % 2 == 0) ? BulkheadDomain.PPT_PIPELINE : BulkheadDomain.COMPARE_EXPERIMENT;
                overflowFutures.add(dispatcher.submitVirtual(target, () -> "unexpected")
                        .handle((ok, err) -> {
                            if (err != null && extractCause(err) instanceof BulkheadRejectedException rej) {
                                assertThat(rej.retryAfterSeconds()).isGreaterThan(0);
                                heavyRejected.incrementAndGet();
                            }
                            return null;
                        }));
            }

            // 3. 在重型域完全饱和的同时，发起 200 并发虚拟线程请求涌入 INTERACTIVE_QA (120) 与 TOOL_FANOUT (80)
            AtomicInteger qaSuccess = new AtomicInteger(0);
            AtomicInteger fanoutSuccess = new AtomicInteger(0);
            AtomicInteger virtualThreadCount = new AtomicInteger(0);
            List<CompletableFuture<Void>> fastFutures = new ArrayList<>();
            long fastStartNanos = System.nanoTime();

            for (int i = 0; i < 120; i++) {
                fastFutures.add(dispatcher.submitVirtual(BulkheadDomain.INTERACTIVE_QA, () -> {
                    if (Thread.currentThread().isVirtual()) {
                        virtualThreadCount.incrementAndGet();
                    }
                    Thread.sleep(8L);
                    return "qa-ok";
                }).thenAccept(v -> qaSuccess.incrementAndGet()));
            }
            for (int i = 0; i < 80; i++) {
                fastFutures.add(dispatcher.submitVirtual(BulkheadDomain.TOOL_FANOUT, () -> {
                    if (Thread.currentThread().isVirtual()) {
                        virtualThreadCount.incrementAndGet();
                    }
                    Thread.sleep(6L);
                    return "fanout-ok";
                }).thenAccept(v -> fanoutSuccess.incrementAndGet()));
            }

            CompletableFuture.allOf(fastFutures.toArray(CompletableFuture[]::new)).get(10, TimeUnit.SECONDS);
            long fastWallClockMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - fastStartNanos);

            CompletableFuture.allOf(overflowFutures.toArray(CompletableFuture[]::new)).get(5, TimeUnit.SECONDS);
            long overflowWallClockMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - overflowStartNanos);

            // 释放慢任务
            releaseHeavyLatch.countDown();
            CompletableFuture.allOf(heavyFutures.toArray(CompletableFuture[]::new)).get(5, TimeUnit.SECONDS);

            assertThat(qaSuccess.get()).isEqualTo(120);
            assertThat(fanoutSuccess.get()).isEqualTo(80);
            assertThat(virtualThreadCount.get()).isEqualTo(200);
            assertThat(heavyRejected.get()).isGreaterThanOrEqualTo(18);
            assertThat(fastWallClockMs).isLessThan(3500L);
            assertThat(overflowWallClockMs).isLessThan(2000L);

            // 4. 压测结束后严格验证全部四域 activeCount == 0 && waiterCount == 0（0 许可泄漏）
            List<BulkheadDomainStat> stats = dispatcher.snapshotStats();
            assertThat(stats).hasSize(4);
            for (BulkheadDomainStat stat : stats) {
                assertThat(stat.activeCount()).as("activeCount for %s", stat.domain()).isZero();
                assertThat(stat.waiterCount()).as("waiterCount for %s", stat.domain()).isZero();
            }
            System.out.printf("BULKHEAD_STRESS_REPORT qa=%d/120 fanout=%d/80 fastWallMs=%d heavyRejected=%d/24%n",
                    qaSuccess.get(), fanoutSuccess.get(), fastWallClockMs, heavyRejected.get());
        } finally {
            dispatcher.destroy();
        }
    }

    @Test
    void fixedSlotUserConcurrencyQuotaEnforcesLimitAndAclWhitelist() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getRuntime().setMaxActiveRunsPerUser(2);

        Map<String, String> redisKV = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(inv -> redisKV.putIfAbsent(inv.getArgument(0), inv.getArgument(1)) == null);
        when(valueOps.get(anyString())).thenAnswer(inv -> redisKV.get(inv.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(inv -> redisKV.remove(inv.getArgument(0)) != null);

        DistributedSessionLeaseManager leaseManager = new DistributedSessionLeaseManager(redis, props);
        LeaseHandle slot0 = leaseManager.acquireUserQuotaSlot("stu_1", "run_1");
        LeaseHandle slot1 = leaseManager.acquireUserQuotaSlot("stu_1", "run_2");
        assertThat(slot0.key()).isEqualTo("slp:as:quota:user:stu_1:slot:0");
        assertThat(slot1.key()).isEqualTo("slp:as:quota:user:stu_1:slot:1");

        // 第 3 并发超过上限 2 -> 触发 BulkheadRejectedException (HTTP 429)
        assertThatThrownBy(() -> leaseManager.acquireUserQuotaSlot("stu_1", "run_3"))
                .isInstanceOf(BulkheadRejectedException.class)
                .satisfies(e -> assertThat(((BulkheadRejectedException) e).code()).isEqualTo("USER_CONCURRENCY_LIMIT"));

        // 其他学生不受影响
        LeaseHandle otherUser = leaseManager.acquireUserQuotaSlot("stu_2", "run_4");
        assertThat(otherUser.key()).isEqualTo("slp:as:quota:user:stu_2:slot:0");

        // 释放 slot 0 后可立刻复用
        slot0.release();
        LeaseHandle reused = leaseManager.acquireUserQuotaSlot("stu_1", "run_5");
        assertThat(reused.key()).isEqualTo("slp:as:quota:user:stu_1:slot:0");

        reused.release();
        slot1.release();
        otherUser.release();
        assertThat(redisKV).isEmpty();

        verify(valueOps, never()).increment(anyString());
        verify(valueOps, never()).decrement(anyString());
        verify(valueOps, never()).multiGet(any());
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForHash();
    }

    private static Throwable extractCause(Throwable t) {
        if (t instanceof ExecutionException ee && ee.getCause() != null) {
            return ee.getCause();
        }
        return t;
    }
}
