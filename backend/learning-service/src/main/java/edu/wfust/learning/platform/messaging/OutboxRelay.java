package edu.wfust.learning.platform.messaging;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import edu.wfust.learning.platform.entity.LearningEventEntity;
import edu.wfust.learning.platform.mapper.LearningEventMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

@Component
public class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration LOCK_LEASE = Duration.ofMillis(2500);

    private final LearningEventMapper eventMapper;
    private final RabbitTemplate rabbitTemplate;
    private final RedisCacheClient cache;

    public OutboxRelay(LearningEventMapper eventMapper, RabbitTemplate rabbitTemplate) {
        this(eventMapper, rabbitTemplate, (RedisCacheClient) null);
    }

    OutboxRelay(LearningEventMapper eventMapper, RabbitTemplate rabbitTemplate, RedisCacheClient cache) {
        this.eventMapper = eventMapper;
        this.rabbitTemplate = rabbitTemplate;
        this.cache = cache;
    }

    @Autowired
    public OutboxRelay(LearningEventMapper eventMapper, RabbitTemplate rabbitTemplate,
                       ObjectProvider<RedisCacheClient> cacheProvider) {
        this(eventMapper, rabbitTemplate, cacheProvider == null ? null : cacheProvider.getIfAvailable());
    }

    @Scheduled(fixedDelayString = "${OUTBOX_RELAY_DELAY_MS:3000}")
    public void relayPending() {
        String lockToken = UUID.randomUUID().toString();
        if (cache != null && !cache.tryLock(RedisKeys.outboxRelayLock(), lockToken, LOCK_LEASE)) {
            return;
        }
        try {
            for (LearningEventEntity event : eventMapper.findPending()) {
                try {
                    var correlation = new org.springframework.amqp.rabbit.connection.CorrelationData(event.getEventId());
                    rabbitTemplate.convertAndSend(LearningEventPublisher.EXCHANGE, event.getEventType(), event.getPayloadJson(), correlation);
                    var confirmation = correlation.getFuture().get(5, java.util.concurrent.TimeUnit.SECONDS);
                    ReturnedMessage returned = correlation.getReturned();
                    if (returned != null) {
                        // 不可路由的死信/异常路由键事件仅记录并跳过，避免造成队头阻塞拖垮后续正常事件
                        log.warn("Outbox message unroutable [eventId={}, type={}, replyCode={}, replyText={}]",
                                event.getEventId(), event.getEventType(), returned.getReplyCode(), returned.getReplyText());
                        continue;
                    }
                    if (!confirmation.ack()) {
                        log.warn("Outbox delivery broker nack [eventId={}, type={}, reason={}]",
                                event.getEventId(), event.getEventType(), confirmation.reason());
                        return;
                    }
                    eventMapper.update(null, new UpdateWrapper<LearningEventEntity>().eq("id", event.getId()).isNull("published_at")
                            .set("published_at", LocalDateTime.now()));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception exception) {
                    log.warn("Outbox delivery deferred [eventId={}, type={}]: {}",
                            event.getEventId(), event.getEventType(), exception.getMessage());
                    return;
                }
            }
        } finally {
            if (cache != null) {
                cache.unlock(RedisKeys.outboxRelayLock(), lockToken);
            }
        }
    }
}
