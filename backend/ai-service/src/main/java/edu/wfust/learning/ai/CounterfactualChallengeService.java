package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Challenge;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Edge;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Verification;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 反事实边界追问会话服务（单键 Redis slp:as:cf:{userId}:{challengeId} + 有界 LRU 兜底 + 记忆/轨迹/观测闭环）。
 */
@Service
public class CounterfactualChallengeService {
    private static final Logger log = LoggerFactory.getLogger(CounterfactualChallengeService.class);
    static final String KEY_PREFIX = "slp:as:cf:";
    static final Duration CHALLENGE_TTL = Duration.ofMinutes(30);

    public record StoredChallenge(String ownerUserId, Challenge challenge) { }

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;
    private final BoundedLruMap<String, StoredChallenge> memoryStore = new BoundedLruMap<>(512);

    public CounterfactualChallengeService() {
        this((StringRedisTemplate) null, new ObjectMapper(), null, null, null, null);
    }

    @Autowired
    public CounterfactualChallengeService(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper,
            ObjectProvider<AgentBulkheadDispatcher> bulkheadProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            ObjectProvider<AclSafeRedisDialogueTrajectoryStore> trajectoryProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                objectMapper == null ? new ObjectMapper() : objectMapper,
                bulkheadProvider == null ? null : bulkheadProvider.getIfAvailable(),
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                trajectoryProvider == null ? null : trajectoryProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    public CounterfactualChallengeService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            AgentBulkheadDispatcher bulkheadDispatcher,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AclSafeRedisDialogueTrajectoryStore trajectoryStore,
            AgentObservabilityStore observabilityStore
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.bulkheadDispatcher = bulkheadDispatcher;
        this.episodicMemoryStore = episodicMemoryStore;
        this.trajectoryStore = trajectoryStore;
        this.observabilityStore = observabilityStore;
    }

    public CounterfactualChallengeController.GenerateResponse generate(String userId, List<Edge> triples) {
        Challenge challenge = CounterfactualChallengeBuilder.build(triples);
        String id = "cf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        save(userId, id, new StoredChallenge(userId, challenge));
        return new CounterfactualChallengeController.GenerateResponse(
                id,
                challenge.anchorSubject(),
                challenge.anchorPredicate(),
                challenge.anchorObject(),
                challenge.scenarioPrompt(),
                challenge.guidingHint()
        );
    }

    public CounterfactualChallengeController.VerifyResponse verify(String userId, String challengeId, String reasoning) {
        long startNanos = System.nanoTime();
        StoredChallenge stored = load(userId, challengeId);
        if (stored == null || !userId.equals(stored.ownerUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "反事实挑战不存在或无权访问");
        }
        Verification v = CounterfactualChallengeBuilder.verify(stored.challenge(), reasoning);
        Challenge c = stored.challenge();

        if (episodicMemoryStore != null) {
            try {
                if (v.passed()) {
                    String key = UnderstandingEvidenceAssessor.tripleKey(
                            c.anchorSubject(), c.anchorPredicate(), c.anchorObject());
                    episodicMemoryStore.recordVerification(userId, key);
                } else {
                    episodicMemoryStore.recordMisconception(
                            userId,
                            c.anchorSubject(),
                            c.anchorPredicate(),
                            c.anchorObject(),
                            c.anchorSubject(),
                            MisconceptionSource.COUNTERFACTUAL_CHALLENGE
                    );
                }
            } catch (RuntimeException ex) {
                log.debug("Counterfactual episodic memory sync skipped: {}", ex.getMessage());
            }
        }
        if (trajectoryStore != null) {
            try {
                trajectoryStore.recordObservation(
                        userId, c.anchorSubject(), v.score() / 100.0, "COUNTERFACTUAL_CHALLENGE");
            } catch (RuntimeException ex) {
                log.debug("Counterfactual trajectory sync skipped: {}", ex.getMessage());
            }
        }
        if (observabilityStore != null) {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "COUNTERFACTUAL_CHALLENGE", "反事实边界追问", v.score(), v.passed(), false, durationMs);
        }

        return new CounterfactualChallengeController.VerifyResponse(
                challengeId, v.passed(), v.score(), v.feedback(), v.expectedMechanism());
    }

    private void save(String userId, String challengeId, StoredChallenge state) {
        String key = KEY_PREFIX + userId + ":" + challengeId;
        memoryStore.put(key, state);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(state), CHALLENGE_TTL);
            } catch (RuntimeException ex) {
                log.debug("Redis set failed for counterfactual {}: {}", key, ex.getMessage());
            }
        }
    }

    private StoredChallenge load(String userId, String challengeId) {
        String key = KEY_PREFIX + userId + ":" + challengeId;
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    StoredChallenge parsed = objectMapper.readValue(raw, StoredChallenge.class);
                    if (parsed != null) {
                        memoryStore.put(key, parsed);
                        return parsed;
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("Redis get failed for counterfactual {}: {}", key, ex.getMessage());
            }
        }
        return memoryStore.get(key);
    }

    public <T> T guarded(java.util.function.Supplier<T> supplier) {
        return bulkheadDispatcher != null
                ? bulkheadDispatcher.executeBlocking(BulkheadDomain.INTERACTIVE_QA, supplier)
                : supplier.get();
    }
}
