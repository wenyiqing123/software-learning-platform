package edu.wfust.learning.ai;

import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsGenerateRequest;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsGenerateResponse;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsVerifyRequest;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.ParsonsVerifyResponse;
import edu.wfust.learning.ai.KgParsonsPuzzleModels.StoredParsonsSession;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.Difficulty;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.GeneratedParsonsPuzzle;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.GraphEdgeInput;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.ParsonsVerifyResult;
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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 知识图谱驱动分层 Parsons 流程/拓扑拼装题服务（单键 Redis slp:as:parsons: + 有界 LRU 兜底 + 强制归属校验）。
 */
@Service
public class KgParsonsPuzzleService {
    private static final Logger log = LoggerFactory.getLogger(KgParsonsPuzzleService.class);
    static final String KEY_PREFIX = "slp:as:parsons:";
    static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;
    private final BoundedLruMap<String, StoredParsonsSession> memoryStore = new BoundedLruMap<>(512);

    public KgParsonsPuzzleService(KnowledgeRetrievalEnhancer retrievalEnhancer, ObjectMapper objectMapper) {
        this(retrievalEnhancer, (StringRedisTemplate) null, objectMapper, null, null, null, null);
    }

    @Autowired
    public KgParsonsPuzzleService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper,
            ObjectProvider<AgentBulkheadDispatcher> bulkheadProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            ObjectProvider<AclSafeRedisDialogueTrajectoryStore> trajectoryProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                retrievalEnhancer,
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                objectMapper,
                bulkheadProvider == null ? null : bulkheadProvider.getIfAvailable(),
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                trajectoryProvider == null ? null : trajectoryProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    public KgParsonsPuzzleService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            AgentBulkheadDispatcher bulkheadDispatcher,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AclSafeRedisDialogueTrajectoryStore trajectoryStore,
            AgentObservabilityStore observabilityStore
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.bulkheadDispatcher = bulkheadDispatcher;
        this.episodicMemoryStore = episodicMemoryStore;
        this.trajectoryStore = trajectoryStore;
        this.observabilityStore = observabilityStore;
    }

    public ParsonsGenerateResponse generate(String userId, ParsonsGenerateRequest request) {
        String cleanTopic = request.topic().trim();
        Difficulty diff = KgParsonsPuzzleEngine.parseDifficulty(request.difficulty());
        List<GraphEdgeInput> triples = new ArrayList<>();
        boolean graphAvailable = false;
        if (retrievalEnhancer != null) {
            try {
                PythonKnowledgeResponse resp = bulkheadDispatcher != null
                        ? bulkheadDispatcher.executeBlocking(
                                BulkheadDomain.INTERACTIVE_QA,
                                () -> retrievalEnhancer.retrieve(cleanTopic, List.of(cleanTopic), List.of(), List.of(), true))
                        : retrievalEnhancer.retrieve(cleanTopic, List.of(cleanTopic), List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t != null && t.subject() != null && t.predicate() != null && t.object() != null) {
                            triples.add(new GraphEdgeInput(t.subject().strip(), t.predicate().strip(), t.object().strip()));
                        }
                    }
                }
            } catch (Exception ex) {
                log.debug("Parsons graph retrieval degraded (topic={}): {}", cleanTopic, ex.getMessage());
            }
        }

        GeneratedParsonsPuzzle puzzle = KgParsonsPuzzleEngine.generate(cleanTopic, diff, triples, System.nanoTime());
        String sessionId = "prs_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        StoredParsonsSession session = new StoredParsonsSession(
                userId,
                puzzle.topic(),
                puzzle.expectedStepIds(),
                puzzle.distractorStepIds(),
                puzzle.stepLabelById()
        );
        saveSession(sessionId, session);

        return new ParsonsGenerateResponse(
                sessionId,
                puzzle.topic(),
                puzzle.difficulty(),
                puzzle.source(),
                graphAvailable,
                puzzle.promptInstruction(),
                puzzle.shuffledBlocks(),
                puzzle.expectedStepIds().size(),
                puzzle.distractorStepIds().size(),
                puzzle.academicNote()
        );
    }

    public ParsonsVerifyResponse verify(String userId, ParsonsVerifyRequest request) {
        long t0 = System.nanoTime();
        StoredParsonsSession session = loadSession(request.sessionId());
        if (session == null || !userId.equals(session.ownerUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Parsons 拼装会话不存在或无权访问");
        }
        ParsonsVerifyResult result = KgParsonsPuzzleEngine.verify(
                session.expectedStepIds(),
                session.distractorStepIds(),
                session.stepLabelById(),
                request.submittedStepIds()
        );

        String topic = (session.topic() == null || session.topic().isBlank()) ? "流程拓扑拼装" : session.topic();
        if (episodicMemoryStore != null && !result.passed()) {
            try {
                episodicMemoryStore.recordMisconception(
                        userId,
                        topic,
                        "先修/流程顺序",
                        result.includedDistractors().isEmpty() ? "步骤拓扑逆序" : "干扰步骤误判",
                        topic,
                        MisconceptionSource.KG_PARSONS_PUZZLE
                );
            } catch (RuntimeException ex) {
                log.debug("Parsons episodic sync skipped: {}", ex.getMessage());
            }
        }
        if (trajectoryStore != null) {
            try {
                trajectoryStore.recordObservation(userId, topic, result.score() / 100.0, "KG_PARSONS_PUZZLE");
            } catch (RuntimeException ex) {
                log.debug("Parsons trajectory sync skipped: {}", ex.getMessage());
            }
        }
        if (observabilityStore != null) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "KG_PARSONS_PUZZLE", "图谱 Parsons 拼装", result.score(), result.passed(), false, ms);
        }

        List<String> expectedLabels = result.passed()
                ? session.expectedStepIds().stream().map(id -> session.stepLabelById().getOrDefault(id, id)).toList()
                : List.of();
        return new ParsonsVerifyResponse(request.sessionId(), result, expectedLabels);
    }

    private void saveSession(String sessionId, StoredParsonsSession state) {
        memoryStore.put(sessionId, state);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(KEY_PREFIX + sessionId, objectMapper.writeValueAsString(state), SESSION_TTL);
            } catch (Exception ex) {
                log.debug("Parsons session Redis SET degraded: {}", ex.getMessage());
            }
        }
    }

    private StoredParsonsSession loadSession(String sessionId) {
        StoredParsonsSession mem = memoryStore.get(sessionId);
        if (mem != null) return mem;
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(KEY_PREFIX + sessionId);
                if (raw != null && !raw.isBlank()) {
                    StoredParsonsSession parsed = objectMapper.readValue(raw, StoredParsonsSession.class);
                    memoryStore.put(sessionId, parsed);
                    return parsed;
                }
            } catch (Exception ex) {
                log.debug("Parsons session Redis GET degraded: {}", ex.getMessage());
            }
        }
        return null;
    }
}
