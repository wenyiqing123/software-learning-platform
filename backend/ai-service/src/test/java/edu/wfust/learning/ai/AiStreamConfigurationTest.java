package edu.wfust.learning.ai;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AiStreamConfigurationTest {
    @Test
    void streamWorkersMatchInteractiveBulkheadCapacityAndDeadlinesUseTwoThreads() throws Exception {
        AiStreamConfiguration config = new AiStreamConfiguration();
        ExecutorService workers = config.aiStreamWorkers();
        ScheduledExecutorService deadlines = config.aiStreamDeadlines();
        try {
            assertThat(workers).isInstanceOf(ThreadPoolExecutor.class);
            ThreadPoolExecutor tpe = (ThreadPoolExecutor) workers;
            assertThat(tpe.getCorePoolSize()).isGreaterThanOrEqualTo(16);
            assertThat(tpe.getMaximumPoolSize()).isGreaterThanOrEqualTo(16);
            assertThat(tpe.allowsCoreThreadTimeOut()).isTrue();

            assertThat(deadlines).isInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(((ScheduledThreadPoolExecutor) deadlines).getCorePoolSize()).isEqualTo(2);

            // 验证前 4 个慢任务不会阻塞第 5 个任务并发进入执行
            CountDownLatch slowEntered = new CountDownLatch(4);
            CountDownLatch releaseSlow = new CountDownLatch(1);
            CountDownLatch fifthEntered = new CountDownLatch(1);
            for (int i = 0; i < 4; i++) {
                workers.execute(() -> {
                    slowEntered.countDown();
                    try {
                        releaseSlow.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertThat(slowEntered.await(1, TimeUnit.SECONDS)).isTrue();
            workers.execute(fifthEntered::countDown);
            assertThat(fifthEntered.await(500, TimeUnit.MILLISECONDS)).isTrue();
            releaseSlow.countDown();
        } finally {
            workers.shutdownNow();
            deadlines.shutdownNow();
        }
    }
}
