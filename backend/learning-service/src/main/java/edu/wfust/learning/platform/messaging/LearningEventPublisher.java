package edu.wfust.learning.platform.messaging;

import tools.jackson.databind.ObjectMapper;
import edu.wfust.learning.platform.entity.LearningEventEntity;
import edu.wfust.learning.platform.mapper.LearningEventMapper;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class LearningEventPublisher {
    public static final String EXCHANGE = "slp.learning.events";
    public static final String ROUTING_KEY = "quiz.attempt.submitted";
    public static final String ROUTING_KEY_WRONG_CHANGED = "wrong.question.changed";
    public static final String ROUTING_KEY_COURSE_PROGRESS = "course.progress.updated";
    public static final String ROUTING_KEY_FLASHCARD_REVIEWED = "flashcard.reviewed";

    private final LearningEventMapper eventMapper;
    private final ObjectMapper objectMapper;

    public LearningEventPublisher(LearningEventMapper eventMapper, ObjectMapper objectMapper) {
        this.eventMapper = eventMapper;
        this.objectMapper = objectMapper;
    }

    public void publishAfterCommit(Long userId, Long knowledgePointId, boolean correct, Long attemptId) {
        insertOutboxEvent(ROUTING_KEY, userId, knowledgePointId, correct, attemptId);
    }

    public void publishWrongQuestionChanged(Long userId, Long wrongQuestionId) {
        insertOutboxEvent(ROUTING_KEY_WRONG_CHANGED, userId, null, false, wrongQuestionId);
    }

    public void publishCourseProgressUpdated(Long userId, Long sectionId, boolean completed) {
        insertOutboxEvent(ROUTING_KEY_COURSE_PROGRESS, userId, null, completed, sectionId);
    }

    public void publishFlashcardReviewed(Long userId, Long knowledgePointId) {
        insertOutboxEvent(ROUTING_KEY_FLASHCARD_REVIEWED, userId, knowledgePointId, true, null);
    }

    private void insertOutboxEvent(String eventType, Long userId, Long knowledgePointId, boolean flag, Long refId) {
        String rawTraceId = org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? null
                : edu.wfust.learning.common.TraceHeaders.sanitizeOrGenerate(rawTraceId);
        LearningEvent event = new LearningEvent(UUID.randomUUID(), userId, knowledgePointId, flag, refId, traceId);
        LearningEventEntity row = new LearningEventEntity();
        row.setEventId(event.eventId().toString());
        row.setUserId(userId);
        row.setEventType(eventType);
        try {
            row.setPayloadJson(objectMapper.writeValueAsString(event));
        } catch (Exception exception) {
            throw new IllegalStateException("无法生成学习事件", exception);
        }
        eventMapper.insert(row);
    }
}
