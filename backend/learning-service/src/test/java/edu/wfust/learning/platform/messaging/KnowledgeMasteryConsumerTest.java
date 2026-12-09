package edu.wfust.learning.platform.messaging;

import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.LearningEventEntity;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.LearningEventMapper;
import edu.wfust.learning.platform.mapper.RecommendationSnapshotMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class KnowledgeMasteryConsumerTest {
    @Test
    void unknownEventRowIsRejectedSoTheBrokerCanRetryOrDeadLetterIt() {
        var events = mock(LearningEventMapper.class);
        when(events.findByEventId(anyString())).thenReturn(null);
        var consumer = new KnowledgeMasteryConsumer(new ObjectMapper(), events,
                mock(KnowledgeMasteryMapper.class), mock(StringRedisTemplate.class), mock(RecommendationSnapshotMapper.class));

        String payload = """
                {"eventId":"%s","userId":9,"knowledgePointId":4,"correct":true,"attemptId":11}
                """.formatted(UUID.randomUUID());
        assertThatThrownBy(() -> consumer.consume(payload))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outbox");
    }

    @Test
    void processedEventIsIdempotentAndDoesNotRecordMasteryAgain() throws Exception {
        var events = mock(LearningEventMapper.class);
        var stored = new LearningEventEntity();
        stored.setProcessedAt(LocalDateTime.now());
        when(events.findByEventId(anyString())).thenReturn(stored);
        var mastery = mock(KnowledgeMasteryMapper.class);
        var consumer = new KnowledgeMasteryConsumer(new ObjectMapper(), events, mastery, mock(StringRedisTemplate.class), mock(RecommendationSnapshotMapper.class));

        String payload = """
                {"eventId":"%s","userId":9,"knowledgePointId":4,"correct":true,"attemptId":11}
                """.formatted(UUID.randomUUID());
        consumer.consume(payload);
        verifyNoInteractions(mastery);
    }

    @Test
    void successfulEventInvalidatesRedisAndRecommendationSnapshotAfterCommitRegistration() throws Exception {
        var events = mock(LearningEventMapper.class);
        var stored = new LearningEventEntity();
        stored.setId(7L);
        when(events.findByEventId(anyString())).thenReturn(stored);
        var mastery = mock(KnowledgeMasteryMapper.class);
        var redis = mock(StringRedisTemplate.class);
        var snapshots = mock(RecommendationSnapshotMapper.class);
        var consumer = new KnowledgeMasteryConsumer(new ObjectMapper(), events, mastery, redis, snapshots);

        String payload = """
                {"eventId":"%s","userId":9,"knowledgePointId":4,"correct":true,"attemptId":11}
                """.formatted(UUID.randomUUID());
        consumer.consume(payload);

        verify(mastery).recordAttempt(9L, 4L, true);
        verify(redis).delete("slp:recommendation:9");
        verify(snapshots).deleteForUser(9L);
    }

    @Test
    void enforcesMonotonicPeakMasteryWhenNewScoreExceedsExistingPeak() throws Exception {
        var events = mock(LearningEventMapper.class);
        var stored = new LearningEventEntity();
        stored.setId(8L);
        when(events.findByEventId(anyString())).thenReturn(stored);

        var entity = new KnowledgeMasteryEntity();
        entity.setId(15L);
        entity.setUserId(9L);
        entity.setKnowledgePointId(4L);
        entity.setMasteryScore(new BigDecimal("88.00"));
        entity.setPeakMastery(new BigDecimal("80.00"));

        var mastery = mock(KnowledgeMasteryMapper.class);
        when(mastery.selectOne(any())).thenReturn(entity);

        var consumer = new KnowledgeMasteryConsumer(new ObjectMapper(), events, mastery, mock(StringRedisTemplate.class), mock(RecommendationSnapshotMapper.class));
        String payload = """
                {"eventId":"%s","userId":9,"knowledgePointId":4,"correct":true,"attemptId":12}
                """.formatted(UUID.randomUUID());
        consumer.consume(payload);

        verify(mastery).updateById(argThat((KnowledgeMasteryEntity updated) ->
                updated.getPeakMastery().compareTo(new BigDecimal("88.00")) == 0));
    }

    @Test
    void nonQuizDomainEventEvictsUserAndDashboardCachesWithoutRecordingQuizAttempt() throws Exception {
        var events = mock(LearningEventMapper.class);
        var stored = new LearningEventEntity();
        stored.setId(21L);
        stored.setEventType(LearningEventPublisher.ROUTING_KEY_WRONG_CHANGED);
        when(events.findByEventId(anyString())).thenReturn(stored);

        var mastery = mock(KnowledgeMasteryMapper.class);
        var redis = mock(StringRedisTemplate.class);
        var snapshots = mock(RecommendationSnapshotMapper.class);
        @SuppressWarnings("unchecked")
        var ops = mock(org.springframework.data.redis.core.ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        var consumer = new KnowledgeMasteryConsumer(new ObjectMapper(), events, mastery, redis, snapshots);
        String payload = """
                {"eventId":"%s","userId":15,"knowledgePointId":null,"correct":false,"attemptId":99}
                """.formatted(UUID.randomUUID());
        consumer.consume(payload);

        verifyNoInteractions(mastery);
        verify(redis).delete("slp:recommendation:15");
        verify(redis).delete("slp:dashboard:overview:15");
        verify(ops).set(eq("slp:teaching:dashboard:ver"), anyString(), any(java.time.Duration.class));
        verify(snapshots).deleteForUser(15L);
    }

    @Test
    void publisherCapturesSanitizedTraceIdAndConsumerPropagatesThenRestoresMdc() throws Exception {
        var mapper = new ObjectMapper();
        var events = mock(LearningEventMapper.class);
        var publisher = new LearningEventPublisher(events, mapper);

        org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, "trace-outbox-99");
        java.util.concurrent.atomic.AtomicReference<LearningEventEntity> captured = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(inv -> {
            captured.set(inv.getArgument(0));
            return 1;
        }).when(events).insert(any(LearningEventEntity.class));
        try {
            publisher.publishAfterCommit(19L, 6L, true, 77L);
        } finally {
            org.slf4j.MDC.clear();
        }

        LearningEventEntity publishedRow = captured.get();
        assertThat(publishedRow).isNotNull();
        assertThat(publishedRow.getPayloadJson()).contains("\"traceId\":\"trace-outbox-99\"");

        var stored = new LearningEventEntity();
        stored.setId(31L);
        stored.setEventType(LearningEventPublisher.ROUTING_KEY);
        when(events.findByEventId(publishedRow.getEventId())).thenReturn(stored);

        var mastery = mock(KnowledgeMasteryMapper.class);
        java.util.concurrent.atomic.AtomicReference<String> consumerSeenTrace = new java.util.concurrent.atomic.AtomicReference<>();
        doAnswer(inv -> {
            consumerSeenTrace.set(org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY));
            return 1;
        }).when(mastery).recordAttempt(19L, 6L, true);

        var consumer = new KnowledgeMasteryConsumer(mapper, events, mastery,
                mock(StringRedisTemplate.class), mock(RecommendationSnapshotMapper.class));
        org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, "prior-worker-trace");
        try {
            consumer.consume(publishedRow.getPayloadJson());
            assertThat(consumerSeenTrace.get()).isEqualTo("trace-outbox-99");
            assertThat(org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY)).isEqualTo("prior-worker-trace");
        } finally {
            org.slf4j.MDC.clear();
        }
    }
}

