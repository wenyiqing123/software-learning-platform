package edu.wfust.learning.platform.messaging;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.config.RabbitConfig;
import edu.wfust.learning.platform.entity.KnowledgeMasteryEntity;
import edu.wfust.learning.platform.entity.LearningEventEntity;
import edu.wfust.learning.platform.knowledge.MasteryRetentionPolicy;
import edu.wfust.learning.platform.mapper.KnowledgeMasteryMapper;
import edu.wfust.learning.platform.mapper.LearningEventMapper;
import edu.wfust.learning.platform.mapper.RecommendationSnapshotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Component
public class KnowledgeMasteryConsumer {
    private static final Logger log = LoggerFactory.getLogger(KnowledgeMasteryConsumer.class);

    private final ObjectMapper objectMapper;
    private final LearningEventMapper eventMapper;
    private final KnowledgeMasteryMapper masteryMapper;
    private final RecommendationSnapshotMapper snapshots;
    private final RedisCacheClient cache;

    public KnowledgeMasteryConsumer(ObjectMapper objectMapper, LearningEventMapper eventMapper,
                                    KnowledgeMasteryMapper masteryMapper, StringRedisTemplate redis,
                                    RecommendationSnapshotMapper snapshots) {
        this.objectMapper = objectMapper;
        this.eventMapper = eventMapper;
        this.masteryMapper = masteryMapper;
        this.snapshots = snapshots;
        this.cache = new RedisCacheClient(redis, objectMapper, true);
    }

    @Autowired
    public KnowledgeMasteryConsumer(ObjectMapper objectMapper, LearningEventMapper eventMapper,
                                    KnowledgeMasteryMapper masteryMapper,
                                    RecommendationSnapshotMapper snapshots,
                                    ObjectProvider<RedisCacheClient> cacheProvider,
                                    ObjectProvider<StringRedisTemplate> redisProvider) {
        this.objectMapper = objectMapper;
        this.eventMapper = eventMapper;
        this.masteryMapper = masteryMapper;
        this.snapshots = snapshots;
        RedisCacheClient provided = cacheProvider == null ? null : cacheProvider.getIfAvailable();
        this.cache = provided != null
                ? provided
                : new RedisCacheClient(redisProvider == null ? null : redisProvider.getIfAvailable(), objectMapper, true);
    }

    @RabbitListener(queues = RabbitConfig.QUEUE)
    @Transactional
    public void consume(String payload) throws Exception {
        LearningEvent event;
        try {
            event = objectMapper.readValue(payload, LearningEvent.class);
        } catch (Exception ex) {
            log.error("Failed to deserialize learning event payload before DLQ/retry: {}", ex.getMessage());
            throw ex;
        }
        String previousTraceId = org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
        if (event.traceId() != null && !event.traceId().isBlank()) {
            org.slf4j.MDC.put(
                    edu.wfust.learning.common.TraceHeaders.MDC_KEY,
                    edu.wfust.learning.common.TraceHeaders.sanitizeOrGenerate(event.traceId())
            );
        }
        try {
            LearningEventEntity stored = eventMapper.findByEventId(event.eventId().toString());
            if (stored == null) {
                log.warn("Learning event outbox row not found for eventId={}", event.eventId());
                throw new IllegalStateException("learning event outbox row not found");
            }
            if (stored.getProcessedAt() != null) {
                return;
            }

            boolean isQuizAttempt = stored.getEventType() == null
                    || LearningEventPublisher.ROUTING_KEY.equals(stored.getEventType());
            if (isQuizAttempt && event.knowledgePointId() != null) {
                masteryMapper.recordAttempt(event.userId(), event.knowledgePointId(), Boolean.TRUE.equals(event.correct()));
                KnowledgeMasteryEntity current = masteryMapper.selectOne(new QueryWrapper<KnowledgeMasteryEntity>()
                        .eq("user_id", event.userId())
                        .eq("knowledge_point_id", event.knowledgePointId())
                        .last("LIMIT 1"));
                if (current != null && current.getMasteryScore() != null) {
                    BigDecimal nextPeak = MasteryRetentionPolicy.monotonicPeak(current.getPeakMastery(), current.getMasteryScore());
                    if (current.getPeakMastery() == null || nextPeak.compareTo(current.getPeakMastery()) != 0) {
                        current.setPeakMastery(nextPeak);
                        masteryMapper.updateById(current);
                    }
                }
            }

            try {
                snapshots.deleteForUser(event.userId());
            } catch (RuntimeException ignored) {
                // 事务内提前清理旧快照，避免 afterCommit 并发反向删错其他线程重建的新快照
            }
            eventMapper.update(null, new UpdateWrapper<LearningEventEntity>().eq("id", stored.getId()).set("processed_at", LocalDateTime.now()));
            cache.runAfterCommit(() -> {
                String catalogVer = cache.currentVersion(RedisKeys.catalogVersion());
                cache.delete(
                        RedisKeys.recommendation(event.userId(), catalogVer),
                        RedisKeys.dashboardOverview(event.userId(), catalogVer),
                        RedisKeys.learnerScaffoldSignal(event.userId())
                );
                cache.bumpVersion(RedisKeys.teachingDashboardVersion());
                cache.bumpVersion(RedisKeys.userReportVersion(event.userId()));
            });
        } finally {
            if (previousTraceId == null || previousTraceId.isBlank()) {
                org.slf4j.MDC.remove(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
            } else {
                org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, previousTraceId);
            }
        }
    }
}
