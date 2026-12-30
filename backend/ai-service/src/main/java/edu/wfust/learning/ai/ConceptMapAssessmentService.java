package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.ConceptMapChallengeResponse;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapRequest;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapResponse;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.StoredChallenge;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ConceptMapEvaluation;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ReferenceEdge;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 学生自建概念图评估服务（零标准边泄露、按 userId 严格隔离、单键 Redis ACL 合规）。
 */
@Service
public class ConceptMapAssessmentService {
    private static final Logger log = LoggerFactory.getLogger(ConceptMapAssessmentService.class);
    static final String KEY_PREFIX = "slp:as:cmap:";
    static final Duration CHALLENGE_TTL = Duration.ofMinutes(30);
    private static final List<String> DEFAULT_RELATIONS = List.of(
            "前置于", "依赖于", "包含", "属于", "用于", "验证", "产出", "区别于"
    );

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;
    private final BoundedLruMap<String, StoredChallenge> memoryStore = new BoundedLruMap<>(512);

    public ConceptMapAssessmentService(KnowledgeRetrievalEnhancer retrievalEnhancer, ObjectMapper objectMapper) {
        this(retrievalEnhancer, (StringRedisTemplate) null, objectMapper, null, null, null, null);
    }

    @Autowired
    public ConceptMapAssessmentService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper,
            ObjectProvider<edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher> bulkheadProvider,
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

    public ConceptMapAssessmentService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this(retrievalEnhancer, redisTemplate, objectMapper, null, null, null, null);
    }

    public ConceptMapAssessmentService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher
    ) {
        this(retrievalEnhancer, redisTemplate, objectMapper, bulkheadDispatcher, null, null, null);
    }

    public ConceptMapAssessmentService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher,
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

    public ConceptMapChallengeResponse createChallenge(String userId, String topic, int maxNodes) {
        String cleanTopic = topic == null ? "" : topic.strip();
        if (cleanTopic.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供概念图主题名称");
        }
        int nodeLimit = Math.max(4, Math.min(8, maxNodes));

        List<ReferenceEdge> refs = new ArrayList<>();
        Set<String> nodes = new LinkedHashSet<>();
        Set<String> relations = new LinkedHashSet<>(DEFAULT_RELATIONS);
        try {
            PythonKnowledgeResponse resp = bulkheadDispatcher != null
                    ? bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.INTERACTIVE_QA,
                    () -> retrievalEnhancer.retrieve(cleanTopic, List.of(cleanTopic), List.of(), List.of(), true))
                    : retrievalEnhancer.retrieve(cleanTopic, List.of(cleanTopic), List.of(), List.of(), true);
            if (resp != null && !resp.triples().isEmpty()) {
                for (PythonTriple t : resp.triples()) {
                    if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) {
                        continue;
                    }
                    String s = t.subject().strip();
                    String p = t.predicate().strip();
                    String o = t.object().strip();
                    if (s.isEmpty() || p.isEmpty() || o.isEmpty() || s.equalsIgnoreCase(o)) {
                        continue;
                    }
                    if (!nodes.contains(s) && nodes.size() >= nodeLimit) {
                        continue;
                    }
                    if (!nodes.contains(o) && nodes.size() >= nodeLimit) {
                        continue;
                    }
                    nodes.add(s);
                    nodes.add(o);
                    relations.add(p);
                    refs.add(new ReferenceEdge(s, p, o));
                    if (refs.size() >= 8) {
                        break;
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.info("Concept map challenge graph retrieval degraded: {}", ex.getMessage());
        }

        if (refs.isEmpty() || nodes.size() < 2) {
            return new ConceptMapChallengeResponse(
                    "",
                    cleanTopic,
                    cleanTopic,
                    List.of(),
                    List.copyOf(DEFAULT_RELATIONS),
                    0,
                    false,
                    "当前主题在课程图谱中暂未检索到足够的关联三元组（至少需要 2 个概念与 1 条关系），请换用核心知识点重试。"
            );
        }

        String challengeId = "cm-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        List<String> nodeList = List.copyOf(nodes);
        StoredChallenge stored = new StoredChallenge(challengeId, userId, cleanTopic, nodeList, List.copyOf(refs));
        saveChallenge(stored);

        // 零答案泄露：不返回 refs，仅返回节点集合、候选关系词表和目标边数量
        return new ConceptMapChallengeResponse(
                challengeId,
                cleanTopic,
                nodeList.get(0),
                nodeList,
                relations.stream().limit(10).toList(),
                refs.size(),
                true,
                "请选用下方概念节点自行连线构建有向关系图，系统将从结构拓扑与命题语义两个维度评估你的概念理解。"
        );
    }

    public EvaluateConceptMapResponse evaluate(String userId, EvaluateConceptMapRequest request) {
        long startNanos = System.nanoTime();
        StoredChallenge stored = loadChallenge(userId, request.challengeId());
        if (stored == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "概念图挑战已过期或不存在，请重新发起。");
        }
        if (!stored.userId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权提交他人的概念图挑战。");
        }

        ConceptMapEvaluation evaluation = ConceptMapAlignmentEvaluator.evaluate(
                stored.conceptNodes(),
                request.edges() == null ? List.of() : request.edges(),
                stored.referenceEdges()
        );
        int scorePct = Math.max(0, Math.min(100, evaluation.alignmentScore()));
        if (episodicMemoryStore != null) {
            try {
                for (var verdict : evaluation.edgeVerdicts()) {
                    if ("MATCHED".equals(verdict.status())) {
                        episodicMemoryStore.recordVerification(userId,
                                UnderstandingEvidenceAssessor.tripleKey(verdict.source(), verdict.relation(), verdict.target()));
                    } else if ("REVERSED_DIRECTION".equals(verdict.status()) || "EXTRANEOUS_OR_WRONG".equals(verdict.status())) {
                        episodicMemoryStore.recordMisconception(
                                userId, verdict.source(), verdict.relation(), verdict.target(),
                                stored.topic(), MisconceptionSource.CONCEPT_MAP_ALIGNMENT);
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("Concept map episodic sync skipped: {}", ex.getMessage());
            }
        }
        if (trajectoryStore != null) {
            try {
                trajectoryStore.recordObservation(userId, stored.topic(), scorePct / 100.0, "CONCEPT_MAP_ALIGNMENT");
            } catch (RuntimeException ex) {
                log.debug("Concept map trajectory sync skipped: {}", ex.getMessage());
            }
        }
        if (observabilityStore != null) {
            long ms = (System.nanoTime() - startNanos) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun("CONCEPT_MAP_ALIGNMENT", "概念图自建对齐", scorePct, scorePct >= 60, false, ms);
        }
        return new EvaluateConceptMapResponse(
                stored.challengeId(),
                stored.topic(),
                evaluation,
                evaluation.matchedCount(),
                evaluation.missingCount(),
                evaluation.reversedCount() + evaluation.extraneousCount()
        );
    }

    private void saveChallenge(StoredChallenge stored) {
        String key = buildKey(stored.userId(), stored.challengeId());
        memoryStore.put(key, stored);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(stored), CHALLENGE_TTL);
            } catch (RuntimeException ex) {
                log.debug("Redis set failed for concept map challenge {}: {}", key, ex.getMessage());
            }
        }
    }

    private StoredChallenge loadChallenge(String userId, String challengeId) {
        String key = buildKey(userId, challengeId);
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    return objectMapper.readValue(raw, StoredChallenge.class);
                }
            } catch (RuntimeException ex) {
                log.debug("Redis get failed for concept map challenge {}: {}", key, ex.getMessage());
            }
        }
        return memoryStore.get(key);
    }

    private static String buildKey(String userId, String challengeId) {
        String safeUser = (userId == null || userId.isBlank()) ? "__anon__" : userId.strip();
        String safeId = (challengeId == null || challengeId.isBlank()) ? "" : challengeId.strip();
        return KEY_PREFIX + safeUser + ":" + safeId;
    }
}
