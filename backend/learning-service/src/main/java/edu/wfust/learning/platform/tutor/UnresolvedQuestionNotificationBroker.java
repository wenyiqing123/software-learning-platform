package edu.wfust.learning.platform.tutor;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 教师答疑回复实时推送连接注册表（按学生用户 ID 维护活跃 SSE 会话，并隔离断连清理）。
 */
@Component
public class UnresolvedQuestionNotificationBroker {
    private static final long DEFAULT_STREAM_TIMEOUT_MS = 120_000L;
    private final ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>> emittersByStudent = new ConcurrentHashMap<>();
    private final long streamTimeoutMs;

    @Autowired
    public UnresolvedQuestionNotificationBroker() {
        this(DEFAULT_STREAM_TIMEOUT_MS);
    }

    UnresolvedQuestionNotificationBroker(long streamTimeoutMs) {
        this.streamTimeoutMs = streamTimeoutMs;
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
        SseEmitter emitter = new SseEmitter(streamTimeoutMs);
        registerEmitter(studentId, emitter);
        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of("unreadCount", Math.max(0L, initialUnreadCount)), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException disconnected) {
            removeEmitter(studentId, emitter);
        }
        return emitter;
    }

    void registerEmitter(long studentId, SseEmitter emitter) {
        emittersByStudent.computeIfAbsent(studentId, key -> new CopyOnWriteArrayList<>()).add(emitter);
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

    public void publishTeacherReply(long studentId, TeacherReplyNotification notification) {
        if (notification == null) return;
        CopyOnWriteArrayList<SseEmitter> list = emittersByStudent.get(studentId);
        if (list == null || list.isEmpty()) return;
        for (SseEmitter emitter : List.copyOf(list)) {
            try {
                emitter.send(SseEmitter.event()
                        .name("teacher-reply")
                        .data(notification, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException disconnected) {
                removeEmitter(studentId, emitter);
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    // 客户端已断开，安静清理句柄
                }
            }
        }
    }

    public int activeConnectionCount(long studentId) {
        CopyOnWriteArrayList<SseEmitter> list = emittersByStudent.get(studentId);
        return list == null ? 0 : list.size();
    }

    private void removeEmitter(long studentId, SseEmitter emitter) {
        emittersByStudent.computeIfPresent(studentId, (key, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;
        });
    }
}
