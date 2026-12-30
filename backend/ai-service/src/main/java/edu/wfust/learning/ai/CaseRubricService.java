package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import edu.wfust.learning.ai.CaseRubricModels.CasePromptResponse;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseRequest;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseResponse;
import edu.wfust.learning.ai.CaseRubricModels.PublicCriterionOverview;
import edu.wfust.learning.ai.CaseRubricModels.StoredCasePrompt;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.InputGuardAndBudgetMiddleware;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricCriterion;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricEvaluationReport;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricTriple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 软件工程开放案例 KG-Rubric 透明采分服务（符号核验确定性打分，LLM 仅可选润色改进评语且不可推翻分数）。
 */
@Service
public class CaseRubricService {
    private static final Logger log = LoggerFactory.getLogger(CaseRubricService.class);
    static final String KEY_PREFIX = "slp:as:rubric:";
    static final Duration PROMPT_TTL = Duration.ofMinutes(30);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final AiModelClient modelClient;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;
    private final BoundedLruMap<String, StoredCasePrompt> memoryStore = new BoundedLruMap<>(512);

    public CaseRubricService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            @Qualifier("aiModelClient") AiModelClient modelClient,
            ObjectMapper objectMapper
    ) {
        this(retrievalEnhancer, modelClient, (StringRedisTemplate) null, objectMapper, null, null, null, null);
    }

    @Autowired
    public CaseRubricService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            @Qualifier("aiModelClient") AiModelClient modelClient,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper,
            ObjectProvider<edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher> bulkheadProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            ObjectProvider<AclSafeRedisDialogueTrajectoryStore> trajectoryProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                retrievalEnhancer,
                modelClient,
                redisProvider == null ? null : redisProvider.getIfAvailable(),
                objectMapper,
                bulkheadProvider == null ? null : bulkheadProvider.getIfAvailable(),
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                trajectoryProvider == null ? null : trajectoryProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    public CaseRubricService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            AiModelClient modelClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this(retrievalEnhancer, modelClient, redisTemplate, objectMapper, null, null, null, null);
    }

    public CaseRubricService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            AiModelClient modelClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher
    ) {
        this(retrievalEnhancer, modelClient, redisTemplate, objectMapper, bulkheadDispatcher, null, null, null);
    }

    public CaseRubricService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            AiModelClient modelClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AclSafeRedisDialogueTrajectoryStore trajectoryStore,
            AgentObservabilityStore observabilityStore
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.modelClient = modelClient;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.bulkheadDispatcher = bulkheadDispatcher;
        this.episodicMemoryStore = episodicMemoryStore;
        this.trajectoryStore = trajectoryStore;
        this.observabilityStore = observabilityStore;
    }

    public CasePromptResponse generateCase(String userId, String rawTopic) {
        String topic = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(rawTopic == null ? "" : rawTopic).strip();
        List<RubricTriple> triples = new ArrayList<>();
        try {
            PythonKnowledgeResponse resp = bulkheadDispatcher != null
                    ? bulkheadDispatcher.executeBlocking(
                    edu.wfust.learning.ai.agent.runtime.BulkheadDomain.INTERACTIVE_QA,
                    () -> retrievalEnhancer.retrieve(topic, List.of(topic), List.of(), List.of(), true))
                    : retrievalEnhancer.retrieve(topic, List.of(topic), List.of(), List.of(), true);
            if (resp != null) {
                for (PythonTriple t : resp.triples()) {
                    if (t != null && t.subject() != null && t.predicate() != null && t.object() != null
                            && !t.subject().isBlank() && !t.object().isBlank()) {
                        triples.add(new RubricTriple(t.subject(), t.predicate(), t.object()));
                    }
                    if (triples.size() >= 6) {
                        break;
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.info("Case rubric graph lookup degraded: {}", ex.getMessage());
        }

        List<RubricCriterion> criteria = KgRubricEvaluator.buildCriteria(topic, triples);
        if (criteria.isEmpty()) {
            return new CasePromptResponse(
                    "", topic, "", 0, List.of(), false,
                    "当前主题在课程图谱中暂未检索到足够三元组证据，无法合成透明采分案例，请换用核心知识点重试。"
            );
        }

        String promptId = "cr-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String scenario = "【软件工程开放案例】假设你所在的课程项目团队正在围绕「" + topic
                + "」制定工程方案与评审清单。请结合核心概念定义、先后依赖关系与边界约束，分点阐述你的分析思路（建议 100~300 字）。";
        int maxTotal = criteria.stream().mapToInt(RubricCriterion::maxPoints).sum();
        List<PublicCriterionOverview> publicDims = criteria.stream()
                .map(c -> new PublicCriterionOverview(c.criterionId(), c.dimensionLabel(), c.maxPoints()))
                .toList();

        savePrompt(new StoredCasePrompt(promptId, userId, topic, scenario, criteria));
        return new CasePromptResponse(
                promptId, topic, scenario, maxTotal, publicDims, true,
                "本案例将依据课程图谱推导的 " + criteria.size() + " 项透明 Rubric 采分点逐条核验。"
        );
    }

    public EvaluateCaseResponse evaluate(String userId, EvaluateCaseRequest request) {
        long startNanos = System.nanoTime();
        StoredCasePrompt stored = loadPrompt(userId, request.promptId());
        if (stored == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "案例题会话已过期或不存在，请重新生成案例。");
        }
        if (!stored.userId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权提交他人的案例作答。");
        }

        String safeAnswer = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(request.answerText()).strip();
        RubricEvaluationReport report = KgRubricEvaluator.evaluate(safeAnswer, stored.criteria());
        int scorePct = report.maxTotalScore() <= 0
                ? 0
                : (int) Math.round((report.totalScore() * 100.0) / report.maxTotalScore());

        if (episodicMemoryStore != null) {
            try {
                for (var cr : report.criterionResults()) {
                    RubricTriple matchedTriple = stored.criteria().stream()
                            .filter(c -> c.criterionId().equals(cr.criterionId()))
                            .map(RubricCriterion::evidenceTriple)
                            .findFirst()
                            .orElse(null);
                    if (matchedTriple == null) continue;
                    if ("FULL".equals(cr.status())) {
                        episodicMemoryStore.recordVerification(userId,
                                UnderstandingEvidenceAssessor.tripleKey(
                                        matchedTriple.subject(), matchedTriple.predicate(), matchedTriple.object()));
                    } else if ("CONTRADICTED".equals(cr.status()) || "MISSING".equals(cr.status())) {
                        episodicMemoryStore.recordMisconception(userId,
                                matchedTriple.subject(), matchedTriple.predicate(), matchedTriple.object(),
                                stored.topic(), MisconceptionSource.CASE_RUBRIC_GAP);
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("Case rubric episodic sync skipped: {}", ex.getMessage());
            }
        }
        if (trajectoryStore != null) {
            try {
                trajectoryStore.recordObservation(userId, stored.topic(), scorePct / 100.0, "CASE_RUBRIC_GAP");
            } catch (RuntimeException ex) {
                log.debug("Case rubric trajectory sync skipped: {}", ex.getMessage());
            }
        }

        String coachingNote = buildRuleCoaching(report);
        String coachingSource = "RULE_FALLBACK";
        if (modelClient != null && modelClient.settings() != null && modelClient.settings().configured()) {
            try {
                String sys = "你是软件工程教学助教，请根据已经确定的 Rubric 核验结果给出 2~3 句温和具体的改进建议，严禁修改任何分值。";
                String usr = "案例主题：" + stored.topic() + "\n核验摘要：" + report.summaryFeedback()
                        + "\n断裂/缺失关系：" + String.join("；", report.brokenLinks())
                        + "\n请直接输出 2~3 句改进建议文本。";
                var resp = bulkheadDispatcher != null
                        ? bulkheadDispatcher.executeBlocking(
                        edu.wfust.learning.ai.agent.runtime.BulkheadDomain.INTERACTIVE_QA,
                        () -> modelClient.call(usr, sys, 256))
                        : modelClient.call(usr, sys, 256);
                String raw = resp == null || resp.getResult() == null || resp.getResult().getOutput() == null
                        ? "" : resp.getResult().getOutput().getText();
                String cleaned = EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw).strip();
                if (cleaned.length() >= 10) {
                    coachingNote = cleaned;
                    coachingSource = "LLM_COACHING";
                }
            } catch (RuntimeException ex) {
                log.debug("Case rubric coaching degraded to rules: {}", ex.getMessage());
            }
        }
        if (observabilityStore != null) {
            long ms = (System.nanoTime() - startNanos) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "CASE_RUBRIC_GAP", "开放案例 KG-Rubric", scorePct, scorePct >= 60,
                    "RULE_FALLBACK".equals(coachingSource), ms);
        }
        return new EvaluateCaseResponse(stored.promptId(), stored.topic(), report, coachingNote, coachingSource);
    }

    private static String buildRuleCoaching(RubricEvaluationReport report) {
        if (report.brokenLinks().isEmpty()) {
            return "作答已完整覆盖全部图谱 Rubric 采分点，逻辑链条清晰！建议进一步结合真实项目案例说明例外边界。";
        }
        return "建议重点补齐以下逻辑联系：" + String.join("；", report.brokenLinks().stream().limit(3).toList())
                + "。可以先回看对应知识点关系图，再用“因为…所以…”句式重新串联。";
    }

    private void savePrompt(StoredCasePrompt stored) {
        String key = KEY_PREFIX + stored.userId() + ":" + stored.promptId();
        memoryStore.put(key, stored);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(stored), PROMPT_TTL);
            } catch (RuntimeException ex) {
                log.debug("Redis set failed for case rubric {}: {}", key, ex.getMessage());
            }
        }
    }

    private StoredCasePrompt loadPrompt(String userId, String promptId) {
        String key = KEY_PREFIX + userId + ":" + promptId;
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(key);
                if (raw != null && !raw.isBlank()) {
                    return objectMapper.readValue(raw, StoredCasePrompt.class);
                }
            } catch (RuntimeException ex) {
                log.debug("Redis get failed for case rubric {}: {}", key, ex.getMessage());
            }
        }
        return memoryStore.get(key);
    }
}
