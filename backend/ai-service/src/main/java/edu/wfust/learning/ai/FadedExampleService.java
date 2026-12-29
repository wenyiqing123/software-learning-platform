package edu.wfust.learning.ai;

import edu.wfust.learning.ai.FadedExampleModels.FadedGenerateResponse;
import edu.wfust.learning.ai.FadedExampleModels.FadedVerifyRequest;
import edu.wfust.learning.ai.FadedExampleModels.FadedVerifyResponse;
import edu.wfust.learning.ai.FadedExampleModels.StoredFadedSession;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.SynthesizedFadedExample;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.Triple;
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
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 渐隐式样例学习（Faded Worked Examples）服务：
 * 按 userId 严格隔离，单键 Redis ACL 合规（GET/SET EX），生成接口绝不提前泄露 Stage 2/3 标准答案。
 */
@Service
public class FadedExampleService {
    private static final Logger log = LoggerFactory.getLogger(FadedExampleService.class);
    static final String KEY_PREFIX = "slp:as:faded:";
    static final Duration SESSION_TTL = Duration.ofMinutes(30);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Map<String, StoredFadedSession> memoryStore = new ConcurrentHashMap<>();

    public FadedExampleService(KnowledgeRetrievalEnhancer retrievalEnhancer, ObjectMapper objectMapper) {
        this(retrievalEnhancer, (StringRedisTemplate) null, objectMapper);
    }

    @Autowired
    public FadedExampleService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper
    ) {
        this(retrievalEnhancer, redisProvider == null ? null : redisProvider.getIfAvailable(), objectMapper);
    }

    public FadedExampleService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
    }

    public FadedGenerateResponse generate(String userId, String topic) {
        String cleanTopic = topic == null ? "" : topic.strip();
        if (cleanTopic.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请提供知识点主题");
        }
        List<Triple> triples = new ArrayList<>();
        boolean graphAvailable = false;
        if (retrievalEnhancer != null) {
            try {
                PythonKnowledgeResponse resp = retrievalEnhancer.retrieve(
                        cleanTopic, List.of(cleanTopic), List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
                        triples.add(new Triple(t.subject().strip(), t.predicate().strip(), t.object().strip()));
                    }
                }
            } catch (Exception ex) {
                log.debug("Faded example graph retrieval degraded (topic={}): {}", cleanTopic, ex.getMessage());
            }
        }

        SynthesizedFadedExample syn = FadedWorkedExampleSynthesizer.synthesize(cleanTopic, triples);
        String sessionId = "fade_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        StoredFadedSession state = new StoredFadedSession(
                userId,
                syn.stage2AnswerKey(),
                syn.stage2Hint(),
                syn.stage3AnswerKey(),
                syn.stage3Hint()
        );
        saveSession(sessionId, state);

        return new FadedGenerateResponse(
                sessionId,
                syn.topic(),
                graphAvailable,
                syn.stage1Chain(),
                syn.stage2Prompt(),
                syn.stage2Options(),
                syn.stage3Prompt(),
                syn.stage3Options(),
                syn.academicNote()
        );
    }

    public FadedVerifyResponse verify(String userId, FadedVerifyRequest request) {
        StoredFadedSession state = loadSession(request.sessionId());
        if (state == null || !userId.equals(state.ownerUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "渐隐演练会话不存在或无权访问");
        }
        String answerKey = request.stage() == 2 ? state.stage2AnswerKey() : state.stage3AnswerKey();
        String hint = request.stage() == 2 ? state.stage2Hint() : state.stage3Hint();
        boolean correct = answerKey.equalsIgnoreCase(request.selectedKey().trim());
        String feedback = correct
                ? (request.stage() == 2
                ? "补全正确！已掌握该桥接推导步，可继续挑战第 3 阶段独立迁移。"
                : "迁移验证通过！已完成「完整示范 → 渐隐挖空 → 独立迁移」三阶演练。")
                : "本题尚未命中图谱关系，请结合提示再核对一次主宾方向与谓词语义（不直接剧透标准选项字母）。";
        return new FadedVerifyResponse(request.sessionId(), request.stage(), correct, feedback, correct ? "" : hint);
    }

    private void saveSession(String sessionId, StoredFadedSession state) {
        memoryStore.put(sessionId, state);
        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(KEY_PREFIX + sessionId, objectMapper.writeValueAsString(state), SESSION_TTL);
            } catch (Exception ex) {
                log.debug("Faded session Redis SET degraded: {}", ex.getMessage());
            }
        }
    }

    private StoredFadedSession loadSession(String sessionId) {
        StoredFadedSession mem = memoryStore.get(sessionId);
        if (mem != null) return mem;
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(KEY_PREFIX + sessionId);
                if (raw != null && !raw.isBlank()) {
                    StoredFadedSession parsed = objectMapper.readValue(raw, StoredFadedSession.class);
                    memoryStore.put(sessionId, parsed);
                    return parsed;
                }
            } catch (Exception ex) {
                log.debug("Faded session Redis GET degraded: {}", ex.getMessage());
            }
        }
        return null;
    }
}
