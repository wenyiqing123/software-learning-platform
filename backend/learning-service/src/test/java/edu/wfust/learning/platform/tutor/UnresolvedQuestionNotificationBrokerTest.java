package edu.wfust.learning.platform.tutor;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UnresolvedQuestionNotificationBrokerTest {

    @Test
    void enforcesPerStudentCapGlobalCapAndCleansUpInitialSendFailure() throws Exception {
        SseEmitter failingEmitter = mock(SseEmitter.class);
        doThrow(new IOException("broken pipe")).when(failingEmitter).send(any(SseEmitter.SseEventBuilder.class));

        List<SseEmitter> injected = new ArrayList<>();
        var broker = new UnresolvedQuestionNotificationBroker(60_000L, 2, 3) {
            @Override
            SseEmitter createEmitter(long timeoutMs) {
                return injected.isEmpty() ? failingEmitter : injected.remove(0);
            }
        };

        // 1) 初始 send 失败：必须立即移除连接、计数归零，并调用 completeWithError
        broker.subscribe(101L, 2L);
        verify(failingEmitter).completeWithError(any(IOException.class));
        assertThat(broker.activeConnectionCount(101L)).isZero();
        assertThat(broker.totalConnectionCount()).isZero();

        // 2) 正常订阅并测试单用户最多保留 2 条（第 3 条挤掉第 1 条最旧连接）
        SseEmitter s1 = mock(SseEmitter.class);
        SseEmitter s2 = mock(SseEmitter.class);
        SseEmitter s3 = mock(SseEmitter.class);
        SseEmitter other1 = mock(SseEmitter.class);
        SseEmitter other2 = mock(SseEmitter.class);
        injected.addAll(List.of(mock(SseEmitter.class))); // dummy placeholder since empty check removed above
        injected.clear();

        var cappedBroker = new UnresolvedQuestionNotificationBroker(60_000L, 2, 3) {
            int idx = 0;
            final List<SseEmitter> pool = List.of(s1, s2, s3, other1, other2);
            @Override
            SseEmitter createEmitter(long timeoutMs) {
                return pool.get(idx++);
            }
        };

        cappedBroker.subscribe(1L, 0L);
        cappedBroker.subscribe(1L, 0L);
        cappedBroker.subscribe(1L, 0L);
        verify(s1).complete();
        assertThat(cappedBroker.activeConnectionCount(1L)).isEqualTo(2);
        assertThat(cappedBroker.totalConnectionCount()).isEqualTo(2);

        // 3) 全局上限为 3：第 2 位学生第 1 条成功（总 3），第 2 条被 429 拒绝
        cappedBroker.subscribe(2L, 0L);
        assertThat(cappedBroker.totalConnectionCount()).isEqualTo(3);
        assertThatThrownBy(() -> cappedBroker.subscribe(2L, 0L))
                .isInstanceOf(ResponseStatusException.class)
                .matches(ex -> ((ResponseStatusException) ex).getStatusCode().value() == 429);
        assertThat(cappedBroker.totalConnectionCount()).isEqualTo(3);

        // 4) 发布消息时若某个 emitter 断开，自动移除释放名额
        doThrow(new IOException("client gone")).when(s2).send(any(SseEmitter.SseEventBuilder.class));
        cappedBroker.publishTeacherReply(1L, new UnresolvedQuestionNotificationBroker.TeacherReplyNotification(
                9L, "题干", "解答", "王老师", LocalDateTime.now(), 1L));
        verify(s2).completeWithError(any(IOException.class));
        assertThat(cappedBroker.activeConnectionCount(1L)).isEqualTo(1);
        assertThat(cappedBroker.totalConnectionCount()).isEqualTo(2);
    }

    @Test
    void concurrentRegisterAndRemoveLeavesConsistentZeroCounts() throws Exception {
        var broker = new UnresolvedQuestionNotificationBroker(60_000L, 5, 100);
        int threads = 8;
        int iterations = 25;
        var pool = Executors.newFixedThreadPool(threads);
        var startLatch = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                final long studentId = (t % 3) + 1L;
                futures.add(pool.submit(() -> {
                    startLatch.await();
                    for (int i = 0; i < iterations; i++) {
                        SseEmitter emitter = new SseEmitter(60_000L);
                        broker.registerEmitter(studentId, emitter);
                        broker.removeEmitter(studentId, emitter);
                    }
                    return null;
                }));
            }
            startLatch.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
            assertThat(broker.totalConnectionCount()).isZero();
            assertThat(broker.activeConnectionCount(1L)).isZero();
            assertThat(broker.activeConnectionCount(2L)).isZero();
            assertThat(broker.activeConnectionCount(3L)).isZero();
        } finally {
            broker.close();
            pool.shutdownNow();
        }
    }

    @Test
    void heartbeatEvictsBrokenEmittersAndDisconnectUserClosesAllConnectionsForUser() throws Exception {
        SseEmitter healthy = mock(SseEmitter.class);
        SseEmitter broken = mock(SseEmitter.class);
        SseEmitter otherUser = mock(SseEmitter.class);
        List<SseEmitter> queue = new ArrayList<>(List.of(healthy, broken, otherUser));
        var broker = new UnresolvedQuestionNotificationBroker(60_000L, 5, 20, 0L) {
            @Override
            SseEmitter createEmitter(long timeoutMs) {
                return queue.remove(0);
            }
        };
        try {
            broker.subscribe(10L, 0L);
            broker.subscribe(10L, 0L);
            broker.subscribe(20L, 0L);
            assertThat(broker.totalConnectionCount()).isEqualTo(3);

            // 发送心跳时断开的句柄会触发清理，健康句柄和另一名用户保持活跃
            doThrow(new IOException("eof")).when(broken).send(any(SseEmitter.SseEventBuilder.class));
            broker.sendHeartbeats();
            verify(broken).completeWithError(any(IOException.class));
            assertThat(broker.activeConnectionCount(10L)).isEqualTo(1);
            assertThat(broker.totalConnectionCount()).isEqualTo(2);

            // 主动断连仅清理目标用户连接，不误伤其他在线用户
            broker.disconnectUser(10L);
            verify(healthy).complete();
            assertThat(broker.activeConnectionCount(10L)).isZero();
            assertThat(broker.activeConnectionCount(20L)).isEqualTo(1);
            assertThat(broker.totalConnectionCount()).isEqualTo(1);
        } finally {
            broker.close();
        }
    }
}
