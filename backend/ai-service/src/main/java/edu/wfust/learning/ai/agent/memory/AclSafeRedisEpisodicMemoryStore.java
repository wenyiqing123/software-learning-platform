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
    static final int MAX_RESOLVED_HISTORY = 8;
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
        List<EpisodicMisconceptionEntry> nextHistory = new ArrayList<>(current.resolvedHistory());
        EpisodicMisconceptionEntry existing = null;
        for (EpisodicMisconceptionEntry item : current.activeEntries()) {
            if (item != null && (tripleKey.equals(item.tripleKey()) || entryId.equals(item.entryId()))) {
                existing = item;
            }
        }
        // Zep/Graphiti 双时态复发追踪：若该易混关系曾被攻克销项，再次出现时标注 RELAPSED 并保留首次观测时间
        EpisodicMisconceptionEntry relapsedFrom = null;
        if (existing == null) {
            for (int i = 0; i < nextHistory.size(); i++) {
                EpisodicMisconceptionEntry hist = nextHistory.get(i);
                if (hist != null && (tripleKey.equals(hist.tripleKey()) || entryId.equals(hist.entryId()))) {
                    relapsedFrom = hist;
                    nextHistory.remove(i);
                    break;
                }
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
                    now,
                    existing.firstObservedAt(),
                    null,
                    existing.relapseCount(),
                    List.of(),
                    existing.relapseCount() > 0 ? "RELAPSED" : "ACTIVE"
            ));
        } else if (relapsedFrom != null) {
            int nextRelapse = Math.max(0, relapsedFrom.relapseCount()) + 1;
            updated.add(new EpisodicMisconceptionEntry(
                    entryId,
                    cleanSubject,
                    cleanPredicate,
                    cleanObject,
                    tripleKey,
                    cleanKp.isEmpty() ? relapsedFrom.knowledgePoint() : cleanKp,
                    resolvedSource.name(),
                    resolvedSource.label(),
                    Math.max(1, relapsedFrom.occurrenceCount()) + 1,
                    0,
                    TARGET_VERIFY_COUNT,
                    now,
                    relapsedFrom.firstObservedAt(),
                    null,
                    nextRelapse,
                    List.of(),
                    "RELAPSED"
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
                    now,
                    now,
                    null,
                    0,
                    List.of(),
                    "ACTIVE"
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

        List<EpisodicMisconceptionEntry> linked = recomputeSemanticLinks(updated);
        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(linked, current.totalGraduatedCount(), now, nextHistory);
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
        List<EpisodicMisconceptionEntry> nextHistory = new ArrayList<>(current.resolvedHistory());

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
                    // 带 invalidatedAt 双时态归档而非物理擦除，支持复发检测与演进时间线展示
                    nextHistory.add(0, new EpisodicMisconceptionEntry(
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
                            now,
                            item.firstObservedAt(),
                            now,
                            item.relapseCount(),
                            List.of(),
                            "RESOLVED"
                    ));
                    if (nextHistory.size() > MAX_RESOLVED_HISTORY) {
                        nextHistory = new ArrayList<>(nextHistory.subList(0, MAX_RESOLVED_HISTORY));
                    }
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
                            now,
                            item.firstObservedAt(),
                            null,
                            item.relapseCount(),
                            item.linkedEntryIds(),
                            item.relapseCount() > 0 ? "RELAPSED" : "ACTIVE"
                    ));
                }
            } else {
                remaining.add(item);
            }
        }

        if (!matched) {
            return new VerificationOutcome(false, null, current);
        }
        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(
                recomputeSemanticLinks(remaining), nextGraduatedCount, now, nextHistory);
        saveSnapshot(userId, next);
        return new VerificationOutcome(graduated, graduatedRelation, next);
    }

    /**
     * A-MEM（NeurIPS 2025, arXiv:2502.12110）卡片盒语义互联：
     * 按共享主体、客体或所属知识点自动为活跃迷思记忆建立双向关联 ID。
     */
    private static List<EpisodicMisconceptionEntry> recomputeSemanticLinks(List<EpisodicMisconceptionEntry> entries) {
        if (entries == null || entries.size() <= 1) {
            return entries == null ? List.of() : entries;
        }
        List<EpisodicMisconceptionEntry> result = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            EpisodicMisconceptionEntry a = entries.get(i);
            if (a == null) continue;
            List<String> links = new ArrayList<>();
            for (int j = 0; j < entries.size(); j++) {
                if (i == j) continue;
                EpisodicMisconceptionEntry b = entries.get(j);
                if (b == null || b.entryId() == null) continue;
                if (sharesSemanticAnchor(a, b)) {
                    links.add(b.entryId());
                }
            }
            result.add(new EpisodicMisconceptionEntry(
                    a.entryId(), a.subject(), a.predicate(), a.object(), a.tripleKey(),
                    a.knowledgePoint(), a.source(), a.sourceLabel(), a.occurrenceCount(),
                    a.verifiedCount(), a.targetVerifyCount(), a.updatedAt(),
                    a.firstObservedAt(), a.invalidatedAt(), a.relapseCount(),
                    links, a.evolutionStatus()
            ));
        }
        return result;
    }

    private static boolean sharesSemanticAnchor(EpisodicMisconceptionEntry a, EpisodicMisconceptionEntry b) {
        String aSub = normAnchor(a.subject());
        String aObj = normAnchor(a.object());
        String aKp = normAnchor(a.knowledgePoint());
        String bSub = normAnchor(b.subject());
        String bObj = normAnchor(b.object());
        String bKp = normAnchor(b.knowledgePoint());
        if (!aKp.isEmpty() && aKp.equals(bKp)) return true;
        if (!aSub.isEmpty() && (aSub.equals(bSub) || aSub.equals(bObj))) return true;
        return !aObj.isEmpty() && (aObj.equals(bSub) || aObj.equals(bObj));
    }

    private static String normAnchor(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT);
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
        if (filtered.isEmpty() && current.totalGraduatedCount() == 0 && current.resolvedHistory().isEmpty()) {
            return clearAll(userId);
        }
        String now = Instant.ofEpochMilli(clock.millis()).toString();
        EpisodicMemorySnapshot next = new EpisodicMemorySnapshot(
                recomputeSemanticLinks(filtered), current.totalGraduatedCount(), now, current.resolvedHistory());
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
