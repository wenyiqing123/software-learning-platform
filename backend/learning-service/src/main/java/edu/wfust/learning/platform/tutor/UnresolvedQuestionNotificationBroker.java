package edu.wfust.learning.platform.tutor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 教师答疑回复实时推送连接注册表：
 * - 通过 ConcurrentHashMap.compute / computeIfPresent 原子维护每学生列表与全局连接计数，消除 TOCTOU 竞态；
 * - 强制单用户（5 条）与全局（1000 条）连接上限，单用户超限淘汰最旧连接并在锁外 complete() 防死锁；
 * - 初始握手发送失败立即原子移除并 completeWithError() 释放资源；
 * - 提供 25s 定时保活心跳清理失效连接，并支持登出/改密/禁用时主动断连。
 */
@Component
public class UnresolvedQuestionNotificationBroker implements AutoCloseable {
    private static final long DEFAULT_STREAM_TIMEOUT_MS = 120_000L;
    private static final long DEFAULT_HEARTBEAT_INTERVAL_MS = 25_000L;
    static final int DEFAULT_MAX_CONNECTIONS_PER_STUDENT = 5;
    static final int DEFAULT_MAX_TOTAL_CONNECTIONS = 1000;

    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> emittersByStudent = new ConcurrentHashMap<>();
    private final AtomicInteger totalConnections = new AtomicInteger(0);
    private final long streamTimeoutMs;
    private final int maxConnectionsPerStudent;
    private final int maxTotalConnections;
    private final ScheduledExecutorService heartbeatScheduler;

    @Autowired
    public UnresolvedQuestionNotificationBroker() {
        this(DEFAULT_STREAM_TIMEOUT_MS, DEFAULT_MAX_CONNECTIONS_PER_STUDENT,
                DEFAULT_MAX_TOTAL_CONNECTIONS, DEFAULT_HEARTBEAT_INTERVAL_MS);
    }

    UnresolvedQuestionNotificationBroker(long streamTimeoutMs) {
        this(streamTimeoutMs, DEFAULT_MAX_CONNECTIONS_PER_STUDENT, DEFAULT_MAX_TOTAL_CONNECTIONS, 0L);
    }

    UnresolvedQuestionNotificationBroker(long streamTimeoutMs, int maxConnectionsPerStudent, int maxTotalConnections) {
        this(streamTimeoutMs, maxConnectionsPerStudent, maxTotalConnections, 0L);
    }

    UnresolvedQuestionNotificationBroker(long streamTimeoutMs, int maxConnectionsPerStudent,
                                         int maxTotalConnections, long heartbeatIntervalMs) {
        this.streamTimeoutMs = streamTimeoutMs;
        this.maxConnectionsPerStudent = Math.max(1, maxConnectionsPerStudent);
        this.maxTotalConnections = Math.max(this.maxConnectionsPerStudent, maxTotalConnections);
        if (heartbeatIntervalMs > 0) {
            this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon(true).name("sse-heartbeat-", 0).factory());
            this.heartbeatScheduler.scheduleAtFixedRate(
                    this::safeSendHeartbeats, heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
        } else {
            this.heartbeatScheduler = null;
        }
    }

    public record TeacherReplyNotification(
            long questionId,
            String questionSummary,
            String teacherReply,
            String teacherName,
            LocalDateTime repliedAt,
            long unreadCount
    ) { }

    public SseEmitter subscribe(long studentId, long initialUnreadCount) {
        SseEmitter emitter = createEmitter(streamTimeoutMs);
        registerEmitter(studentId, emitter);
        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("unreadCount", Math.max(0L, initialUnreadCount)), MediaType.APPLICATION_JSON));
        } catch (IOException | RuntimeException disconnected) {
            removeEmitter(studentId, emitter);
            try {
                emitter.completeWithError(disconnected);
            } catch (Exception ignored) {
                // 连接已关闭时忽略二次异常
            }
        }
        return emitter;
    }

    SseEmitter createEmitter(long timeoutMs) {
        return new SseEmitter(timeoutMs);
    }

    void registerEmitter(long studentId, SseEmitter emitter) {
        List<SseEmitter> evicted = new ArrayList<>();
        AtomicBoolean registered = new AtomicBoolean(false);
        AtomicBoolean globalLimitExceeded = new AtomicBoolean(false);

        emittersByStudent.compute(studentId, (key, list) -> {
            CopyOnWriteArrayList<SseEmitter> target = list != null ? list : new CopyOnWriteArrayList<>();
            while (target.size() >= maxConnectionsPerStudent) {
                SseEmitter oldest = target.remove(0);
                evicted.add(oldest);
                totalConnections.updateAndGet(cur -> Math.max(0, cur - 1));
            }
            if (tryAcquireGlobalSlot()) {
                target.add(emitter);
                registered.set(true);
                return target;
            }
            globalLimitExceeded.set(true);
            return target.isEmpty() ? null : target;
        });

        for (SseEmitter old : evicted) {
            try {
                old.complete();
            } catch (Exception ignored) {
                // 淘汰旧连接时忽略已完成句柄异常
            }
        }
        if (globalLimitExceeded.get() || !registered.get()) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
            }
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "实时通知连接数已达上限，请关闭多余页面后重试");
        }

        emitter.onCompletion(() -> removeEmitter(studentId, emitter));
        emitter.onTimeout(() -> {
            removeEmitter(studentId, emitter);
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 连接已关闭时忽略二次结束异常
            }
        });
        emitter.onError(error -> removeEmitter(studentId, emitter));
    }

    private boolean tryAcquireGlobalSlot() {
        while (true) {
            int current = totalConnections.get();
            if (current >= maxTotalConnections) {
                return false;
            }
            if (totalConnections.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    public void publishTeacherReply(long studentId, TeacherReplyNotification notification) {
        if (notification == null) return;
        sendToStudentEmitters(studentId, () -> SseEmitter.event()
                .name("teacher-reply")
                .data(notification, MediaType.APPLICATION_JSON));
    }

    private void safeSendHeartbeats() {
        try {
            sendHeartbeats();
        } catch (RuntimeException ignored) {
            // 保护定时任务不因单次异常终止
        }
    }

    void sendHeartbeats() {
        for (Long studentId : List.copyOf(emittersByStudent.keySet())) {
            sendToStudentEmitters(studentId, () -> SseEmitter.event().name("heartbeat").comment("keepalive"));
        }
    }

    private void sendToStudentEmitters(long studentId, Supplier<SseEmitter.SseEventBuilder> eventSupplier) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByStudent.get(studentId);
        if (list == null || list.isEmpty()) return;
        for (SseEmitter emitter : List.copyOf(list)) {
            try {
                emitter.send(eventSupplier.get());
            } catch (IOException | RuntimeException disconnected) {
                removeEmitter(studentId, emitter);
                try {
                    emitter.completeWithError(disconnected);
                } catch (Exception ignored) {
                    // 客户端已断开，安静清理句柄
                }
            }
        }
    }

    /**
     * 主动断开指定用户的全部 SSE 通知连接（登出、改密、禁用账号或踢下线联动）。
     */
    public void disconnectUser(long studentId) {
        List<SseEmitter> toClose = new ArrayList<>();
        emittersByStudent.computeIfPresent(studentId, (key, list) -> {
            if (!list.isEmpty()) {
                toClose.addAll(list);
                int count = list.size();
                list.clear();
                totalConnections.updateAndGet(cur -> Math.max(0, cur - count));
            }
            return null;
        });
        for (SseEmitter emitter : toClose) {
            try {
                emitter.complete();
            } catch (Exception ignored) {
                // 连接已关闭或正在关闭时忽略二次完成异常
            }
        }
    }

    @Override
    @jakarta.annotation.PreDestroy
    public void close() {
        if (heartbeatScheduler != null) {
            heartbeatScheduler.shutdownNow();
        }
    }

    public int activeConnectionCount(long studentId) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByStudent.get(studentId);
        return list == null ? 0 : list.size();
    }

    public int totalConnectionCount() {
        return totalConnections.get();
    }

    void removeEmitter(long studentId, SseEmitter emitter) {
        emittersByStudent.computeIfPresent(studentId, (key, list) -> {
            if (list.remove(emitter)) {
                totalConnections.updateAndGet(cur -> Math.max(0, cur - 1));
            }
            return list.isEmpty() ? null : list;
        });
    }
}
