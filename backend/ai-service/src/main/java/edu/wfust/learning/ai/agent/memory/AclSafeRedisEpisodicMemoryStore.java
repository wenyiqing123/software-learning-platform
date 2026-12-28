package edu.wfust.learning.ai.agent.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.InputGuardAndBudgetMiddleware;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMemorySnapshot;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.EpisodicMisconceptionEntry;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.VerificationOutcome;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * 严格遵循生产单键 Redis ACL 白名单（仅 GET / SET EX / DEL）的跨会话迷思情景记忆账本。
 * 支持最多 6 条结构化三元组易混记录、连续 2 次自主验证自动毕业销项、以及学生一键透明遗忘。
 */
@Component
public class AclSafeRedisEpisodicMemoryStore {
    private static final Logger log = LoggerFactory.getLogger(AclSafeRedisEpisodicMemoryStore.class);
    static final Duration MEMORY_TTL = Duration.ofDays(7);
    static final int MAX_ACTIVE_ENTRIES = 6;
    static final int TARGET_VERIFY_COUNT = 2;
    private static final int MAX_FIELD_CHARS = 80;
    private static final int MAX_MEMORY_USERS = 1_000;
    private static final Pattern UNTRUSTED_TAG_PATTERN =
            Pattern.compile("(?i)<\\s*/?\\s*untrusted_[a-z0-9_\\-]*\\s*>");
    private static final Pattern ANGLE_BRACKET_PATTERN = Pattern.compile("[<>]");

    private final AgentScopeProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final Clock clock;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ReentrantLock memLock = new ReentrantLock();
    private final Map<String, EpisodicMemorySnapshot> memoryFallback = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, EpisodicMemorySnapshot> eldest) {
            return size() > MAX_MEMORY_USERS;
        }
    };

    public AclSafeRedisEpisodicMemoryStore() {
        this(new AgentScopeProperties(), (StringRedisTemplate) null, Clock.systemUTC());
    }

    public AclSafeRedisEpisodicMemoryStore(AgentScopeProperties properties, StringRedisTemplate redisTemplate) {
        this(properties, redisTemplate, Clock.systemUTC());
    }

    @Autowired
    public AclSafeRedisEpisodicMemoryStore(
            AgentScopeProperties properties,
            ObjectProvider<StringRedisTemplate> redisProvider
    ) {
        this(
                properties,
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                Clock.systemUTC()
        );
    }

    public AclSafeRedisEpisodicMemoryStore(
            AgentScopeProperties properties,
            StringRedisTemplate redisTemplate,
            Clock clock
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.redisTemplate = redisTemplate;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public EpisodicMemorySnapshot loadSnapshot(String userId) {
        if (!isValidUser(userId) || !isEnabled()) {
            return EpisodicMemorySnapshot.empty();
        }
        String key = redisKey(userId);
        if (useRedis()) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    EpisodicMemorySnapshot parsed = jsonMapper.readValue(raw, EpisodicMemorySnapshot.class);
                    return parsed == null ? EpisodicMemorySnapshot.empty() : parsed;
                }
            } catch (Exception ex) {
                log.debug("Episodic memory Redis GET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            EpisodicMemorySnapshot cached = memoryFallback.get(key);
            return cached == null ? EpisodicMemorySnapshot.empty() : cached;
        } finally {
            memLock.unlock();
        }
    }

    public EpisodicMemorySnapshot recordMisconception(
            String userId,
            String subject,
            String predicate,
            String object,
            String knowledgePoint,
            MisconceptionSource source
    ) {
        if (!isValidUser(userId) || !isEnabled()) {
            return EpisodicMemorySnapshot.empty();
        }
        String cleanSubject = sanitizeField(subject, MAX_FIELD_CHARS);
        String cleanPredicate = sanitizeField(predicate, 48);
        String cleanObject = sanitizeField(object, MAX_FIELD_CHARS);
        String cleanKp = sanitizeField(knowledgePoint, MAX_FIELD_CHARS);
        if (cleanSubject.isEmpty() || cleanPredicate.isEmpty() || cleanObject.isEmpty()) {
            return loadSnapshot(userId);
        }

        MisconceptionSource resolvedSource = source == null ? MisconceptionSource.WRONG_QUESTION_MICRO_CHECK : source;
        String tripleKey = UnderstandingEvidenceAssessor.tripleKey(cleanSubject, cleanPredicate, cleanObject);
        String entryId = computeEntryId(tripleKey);
        String now = Instant.ofEpochMilli(clock.millis()).toString();

        EpisodicMemorySnapshot current = loadSnapshot(userId);
        List<EpisodicMisconceptionEntry> updated = new ArrayList<>(MAX_ACTIVE_ENTRIES);
        EpisodicMisconceptionEntry existing = null;
        for (EpisodicMisconceptionEntry item : current.activeEntries()) {
            if (item != null && (tripleKey.equals(item.tripleKey()) || entryId.equals(item.entryId()))) {
                existing = item;
            }
        }

        if (existing != null) {
            updated.add(new EpisodicMisconceptionEntry(
                    entryId,
                    cleanSubject,
                    cleanPredicate,
                    cleanObject,
                    tripleKey,
                    cleanKp.isEmpty() ? existing.knowledgePoint() : cleanKp,
                    resolvedSource.name(),
                    resolvedSource.label(),
                    Math.max(1, existing.occurrenceCount()) + 1,
                    Math.max(0, existing.verifiedCount()),
                    TARGET_VERIFY_COUNT,
                    now
            ));
        } else {
            updated.add(new EpisodicMisconceptionEntry(
                    entryId,
                    cleanSubject,
                    cleanPredicate,
                    cleanObject,
                    tripleKey,
                    cleanKp,
                    resolvedSource.name(),
                    resolvedSource.label(),
                    1,
                    0,
                    TARGET_VERIFY_COUNT,
                    now
            ));
        }

        for (EpisodicMisconceptionEntry item : current.activeEntries()) {
            if (item == null || tripleKey.equals(item.tripleKey()) || entryId.equals(item.entryId())) {
                continue;
            }
            if (updated.size() >= MAX_ACTIVE_ENTRIES) {
                break;
            }
            updated.add(item);
        }

        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(updated, current.totalGraduatedCount(), now);
        saveSnapshot(userId, next);
        return next;
    }

    public VerificationOutcome recordVerification(String userId, String tripleKey) {
        if (!isValidUser(userId) || !isEnabled() || tripleKey == null || tripleKey.isBlank()) {
            return new VerificationOutcome(false, null, loadSnapshot(userId));
        }
        String cleanKey = tripleKey.trim();
        EpisodicMemorySnapshot current = loadSnapshot(userId);
        if (current.activeEntries().isEmpty()) {
            return new VerificationOutcome(false, null, current);
        }

        String now = Instant.ofEpochMilli(clock.millis()).toString();
        boolean matched = false;
        boolean graduated = false;
        String graduatedRelation = null;
        int nextGraduatedCount = current.totalGraduatedCount();
        List<EpisodicMisconceptionEntry> remaining = new ArrayList<>(current.activeEntries().size());

        for (EpisodicMisconceptionEntry item : current.activeEntries()) {
            if (item == null) {
                continue;
            }
            if (!matched && cleanKey.equals(item.tripleKey())) {
                matched = true;
                int nextVerified = Math.max(0, item.verifiedCount()) + 1;
                int target = item.targetVerifyCount() > 0 ? item.targetVerifyCount() : TARGET_VERIFY_COUNT;
                if (nextVerified >= target) {
                    graduated = true;
                    nextGraduatedCount += 1;
                    graduatedRelation = item.subject() + " -> " + item.predicate() + " -> " + item.object();
                } else {
                    remaining.add(new EpisodicMisconceptionEntry(
                            item.entryId(),
                            item.subject(),
                            item.predicate(),
                            item.object(),
                            item.tripleKey(),
                            item.knowledgePoint(),
                            item.source(),
                            item.sourceLabel(),
                            item.occurrenceCount(),
                            nextVerified,
                            target,
                            now
                    ));
                }
            } else {
                remaining.add(item);
            }
        }

        if (!matched) {
            return new VerificationOutcome(false, null, current);
        }
        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(remaining, nextGraduatedCount, now);
        saveSnapshot(userId, next);
        return new VerificationOutcome(graduated, graduatedRelation, next);
    }

    public EpisodicMemorySnapshot removeEntry(String userId, String entryId) {
        if (!isValidUser(userId) || entryId == null || entryId.isBlank()) {
            return loadSnapshot(userId);
        }
        String targetId = entryId.trim();
        EpisodicMemorySnapshot current = loadSnapshot(userId);
        List<EpisodicMisconceptionEntry> filtered = current.activeEntries().stream()
                .filter(item -> item != null && !targetId.equals(item.entryId()))
                .toList();
        if (filtered.size() == current.activeEntries().size()) {
            return current;
        }
        if (filtered.isEmpty() && current.totalGraduatedCount() == 0) {
            return clearAll(userId);
        }
        String now = Instant.ofEpochMilli(clock.millis()).toString();
        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(filtered, current.totalGraduatedCount(), now);
        saveSnapshot(userId, next);
        return next;
    }

    public EpisodicMemorySnapshot clearAll(String userId) {
        if (!isValidUser(userId)) {
            return EpisodicMemorySnapshot.empty();
        }
        String key = redisKey(userId);
        if (useRedis()) {
            try {
                redisTemplate.delete(key);
            } catch (Exception ex) {
                log.debug("Episodic memory Redis DEL failed (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            memoryFallback.remove(key);
        } finally {
            memLock.unlock();
        }
        return EpisodicMemorySnapshot.empty();
    }

    private void saveSnapshot(String userId, EpisodicMemorySnapshot snapshot) {
        String key = redisKey(userId);
        if (useRedis()) {
            try {
                String raw = jsonMapper.writeValueAsString(snapshot);
                redisTemplate.opsForValue().set(key, raw, MEMORY_TTL);
                memLock.lock();
                try {
                    memoryFallback.put(key, snapshot);
                } finally {
                    memLock.unlock();
                }
                return;
            } catch (Exception ex) {
                log.debug("Episodic memory Redis SET failed, falling back to memory (key={}): {}", key, ex.getMessage());
            }
        }
        memLock.lock();
        try {
            memoryFallback.put(key, snapshot);
        } finally {
            memLock.unlock();
        }
    }

    static String sanitizeField(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String scrubbed = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(raw);
        scrubbed = UNTRUSTED_TAG_PATTERN.matcher(scrubbed).replaceAll(" ");
        scrubbed = ANGLE_BRACKET_PATTERN.matcher(scrubbed).replaceAll("");
        scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(scrubbed);
        scrubbed = scrubbed.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s{2,}", " ").trim();
        if (scrubbed.length() > maxChars) {
            return scrubbed.substring(0, maxChars).trim();
        }
        return scrubbed;
    }

    static String computeEntryId(String tripleKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((tripleKey == null ? "" : tripleKey).getBytes(StandardCharsets.UTF_8));
            return "mem_" + HexFormat.of().formatHex(hash, 0, 6);
        } catch (Exception ex) {
            return "mem_" + Integer.toHexString(tripleKey == null ? 0 : tripleKey.hashCode());
        }
    }

    private boolean isEnabled() {
        return properties == null
                || properties.getScaffolding() == null
                || properties.getScaffolding().isEpisodicMemoryEnabled();
    }

    private boolean useRedis() {
        return redisTemplate != null
                && "redis".equalsIgnoreCase(properties.getSession().getStore());
    }

    private String redisKey(String userId) {
        String prefix = properties.getSession().getKeyPrefix();
        String cleanPrefix = (prefix == null || prefix.isBlank()) ? "slp:as:" : prefix.trim();
        if (!cleanPrefix.endsWith(":")) {
            cleanPrefix = cleanPrefix + ":";
        }
        return cleanPrefix + "mem:" + userId.trim();
    }

    private static boolean isValidUser(String userId) {
        return userId != null
                && !userId.isBlank()
                && !"__anon__".equals(userId.trim())
                && !"anonymous".equalsIgnoreCase(userId.trim());
    }
}
