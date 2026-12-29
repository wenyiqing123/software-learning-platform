package edu.wfust.learning.ai.agent.memory;

import edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.ConceptTrajectoryEntry;
import edu.wfust.learning.ai.agent.memory.DialogueMasteryTrajectoryModels.DialogueTrajectorySnapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 严格遵循 Redis 6/7 单键 ACL（仅 GET / SET EX / DEL）的 Dialogue-KT 对话理解证据轨迹存储。
 * 按 userId 隔离（slp:as:dkt:{userId}），上限 12 个概念节点，零对话原文或题库答案留存。
 */
@Service
public class AclSafeRedisDialogueTrajectoryStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisDialogueTrajectoryStore.class);
    static final String KEY_PREFIX = "slp:as:dkt:";
    static final Duration ENTRY_TTL = Duration.ofDays(7);
    static final int MAX_CONCEPTS = 12;
    private static final double EMA_ALPHA = 0.45;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Map<String, String> memoryFallback = new ConcurrentHashMap<>();

    public AclSafeRedisDialogueTrajectoryStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this(redisTemplate, objectMapper, Clock.systemUTC());
    }

    @Autowired
    public AclSafeRedisDialogueTrajectoryStore(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper
    ) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), objectMapper, Clock.systemUTC());
    }

    public AclSafeRedisDialogueTrajectoryStore(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public DialogueTrajectorySnapshot loadSnapshot(String userId) {
        String key = buildKey(userId);
        String raw = readSingleKey(key);
        if (raw == null || raw.isBlank()) {
            return new DialogueTrajectorySnapshot(List.of(), 0,
                    DialogueMasteryTrajectoryModels.METHODOLOGY_NOTE, "");
        }
        try {
            DialogueTrajectorySnapshot parsed = objectMapper.readValue(raw, DialogueTrajectorySnapshot.class);
            if (parsed == null) {
                return emptySnapshot();
            }
            return parsed;
        } catch (RuntimeException ex) {
            log.debug("Failed to parse dialogue trajectory snapshot for key={}: {}", key, ex.getMessage());
            return emptySnapshot();
        }
    }

    public DialogueTrajectorySnapshot recordObservation(
            String userId,
            String conceptName,
            double understandingScore,
            String pedagogicalAction
    ) {
        if (conceptName == null || conceptName.isBlank()) {
            return loadSnapshot(userId);
        }
        String cleanConcept = conceptName.strip();
        if (cleanConcept.length() > 64) {
            cleanConcept = cleanConcept.substring(0, 64);
        }
        double score = Math.max(0.0, Math.min(1.0, understandingScore));
        String action = (pedagogicalAction == null || pedagogicalAction.isBlank()) ? "DIRECT_EXPLAIN" : pedagogicalAction.strip();
        Instant now = clock.instant();

        DialogueTrajectorySnapshot current = loadSnapshot(userId);
        Map<String, ConceptTrajectoryEntry> byNorm = new LinkedHashMap<>();
        for (ConceptTrajectoryEntry entry : current.entries()) {
            if (entry != null && entry.conceptName() != null && !entry.conceptName().isBlank()) {
                byNorm.put(normKey(entry.conceptName()), entry);
            }
        }

        String norm = normKey(cleanConcept);
        ConceptTrajectoryEntry prev = byNorm.get(norm);
        ConceptTrajectoryEntry next;
        if (prev == null) {
            String trend = score >= 0.65
                    ? DialogueMasteryTrajectoryModels.TREND_STABLE
                    : DialogueMasteryTrajectoryModels.TREND_NEEDS_REINFORCEMENT;
            next = new ConceptTrajectoryEntry(
                    cleanConcept,
                    1,
                    round3(score),
                    round3(score),
                    trend,
                    action,
                    now.toString()
            );
        } else {
            double ema = EMA_ALPHA * score + (1.0 - EMA_ALPHA) * prev.emaUnderstandingScore();
            double delta = score - prev.emaUnderstandingScore();
            String trend;
            if (delta >= 0.08 && score >= 0.50) {
                trend = DialogueMasteryTrajectoryModels.TREND_IMPROVING;
            } else if (ema < 0.48) {
                trend = DialogueMasteryTrajectoryModels.TREND_NEEDS_REINFORCEMENT;
            } else {
                trend = DialogueMasteryTrajectoryModels.TREND_STABLE;
            }
            next = new ConceptTrajectoryEntry(
                    cleanConcept,
                    prev.turnsObserved() + 1,
                    round3(score),
                    round3(ema),
                    trend,
                    action,
                    now.toString()
            );
        }
        byNorm.put(norm, next);

        List<ConceptTrajectoryEntry> sorted = new ArrayList<>(byNorm.values());
        sorted.sort(Comparator.comparing(ConceptTrajectoryEntry::updatedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        if (sorted.size() > MAX_CONCEPTS) {
            sorted = new ArrayList<>(sorted.subList(0, MAX_CONCEPTS));
        }

        DialogueTrajectorySnapshot updated = new DialogueTrajectorySnapshot(
                sorted,
                sorted.size(),
                DialogueMasteryTrajectoryModels.METHODOLOGY_NOTE,
                now.toString()
        );
        writeSingleKey(buildKey(userId), updated);
        return updated;
    }

    public DialogueTrajectorySnapshot clearAll(String userId) {
        String key = buildKey(userId);
        if (redisTemplate != null) {
            try {
                redisTemplate.delete(key);
            } catch (RuntimeException ex) {
                log.debug("Redis delete failed for dialogue trajectory {}: {}", key, ex.getMessage());
            }
        }
        memoryFallback.remove(key);
        return emptySnapshot();
    }

    private DialogueTrajectorySnapshot emptySnapshot() {
        return new DialogueTrajectorySnapshot(List.of(), 0,
                DialogueMasteryTrajectoryModels.METHODOLOGY_NOTE, "");
    }

    private String readSingleKey(String key) {
        if (redisTemplate != null) {
            try {
                String value = redisTemplate.opsForValue().get(key);
                if (value != null) {
                    return value;
                }
            } catch (RuntimeException ex) {
                log.debug("Redis get failed for dialogue trajectory {}: {}", key, ex.getMessage());
            }
        }
        return memoryFallback.get(key);
    }

    private void writeSingleKey(String key, DialogueTrajectorySnapshot snapshot) {
        try {
            String json = objectMapper.writeValueAsString(snapshot);
            if (redisTemplate != null) {
                try {
                    redisTemplate.opsForValue().set(key, json, ENTRY_TTL);
                    return;
                } catch (RuntimeException ex) {
                    log.debug("Redis set failed for dialogue trajectory {}: {}", key, ex.getMessage());
                }
            }
            if (memoryFallback.size() > 512 && !memoryFallback.containsKey(key)) {
                memoryFallback.clear();
            }
            memoryFallback.put(key, json);
        } catch (RuntimeException ex) {
            log.debug("Failed to serialize dialogue trajectory snapshot: {}", ex.getMessage());
        }
    }

    static String buildKey(String userId) {
        String safe = (userId == null || userId.isBlank()) ? "__anon__" : userId.strip();
        return KEY_PREFIX + safe;
    }

    private static String normKey(String raw) {
        return raw.strip().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}
