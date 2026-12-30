package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class TutorHintService {
    private static final int MAX_EVIDENCE = 5;
    private static final int MAX_EVIDENCE_CACHE_ENTRIES = 128;
    private static final Duration EVIDENCE_CACHE_TTL = Duration.ofMinutes(3);

    private final AiModelClient model;
    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final Clock clock;
    private final Map<EvidenceCacheKey, CachedEvidence> evidenceCache = new ConcurrentHashMap<>();

    public TutorHintService(PythonKnowledgeClient knowledge, @Qualifier("aiModelClient") AiModelClient model) {
        this(knowledge, model, new KnowledgeRetrievalEnhancer(knowledge), Clock.systemUTC());
    }

    @Autowired
    TutorHintService(PythonKnowledgeClient knowledge, @Qualifier("aiModelClient") AiModelClient model,
                     KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this(knowledge, model, retrievalEnhancer, Clock.systemUTC());
    }

    TutorHintService(PythonKnowledgeClient knowledge, AiModelClient model,
                     KnowledgeRetrievalEnhancer retrievalEnhancer, Clock clock) {
        this.model = model;
        this.retrievalEnhancer = retrievalEnhancer;
        this.clock = clock;
    }

    public TutorHintResponse hint(TutorHintRequest request) {
        PreparedHint prepared = prepareHint(request);
        if (prepared.staticContent() != null) {
            return prepared.toResponse(prepared.staticContent());
        }
        return prepared.toResponse(completeAnswer(prepared.userPrompt(), prepared.systemPrompt()));
    }

    /**
     * 预处理分步提示请求并复用短时图谱证据缓存；对外仍仅返回不含提示词的 TutorHintResponse。
     */
    PreparedHint prepareHint(TutorHintRequest request) {
        PythonKnowledgeResponse response = resolveEvidence(request);
        List<TutorHintResponse.HintEvidence> evidence = evidence(response);
        if (response == null || !response.hasEvidence() || evidence.isEmpty()) {
            return new PreparedHint(
                    request.question(),
                    request.level(),
                    false,
                    List.of(),
                    "当前课程知识图谱没有检索到足够证据，暂不展开提示。请先换一个更具体的知识点或查看课程正文。",
                    false,
                    "NO_EVIDENCE",
                    null,
                    null);
        }
        return switch (request.level()) {
            case 1 -> new PreparedHint(request.question(), 1, true, evidence,
                    direction(evidence), true, "GRAPH_DIRECTION", null, null);
            case 2 -> new PreparedHint(request.question(), 2, true, evidence,
                    evidenceText(evidence), true, "GRAPH_EVIDENCE", null, null);
            case 3 -> new PreparedHint(request.question(), 3, true, evidence,
                    null, false, "GRAPH_GROUNDED_MODEL",
                    buildLevelThreeUserPrompt(request.question(), evidence),
                    LEVEL_THREE_SYSTEM_PROMPT);
            default -> throw new IllegalArgumentException("提示层级必须是 1、2 或 3");
        };
    }

    /**
     * 流式生成 L3 图谱 grounding 解析分块，复用 AiModelClient 既有的超时与错误映射。
     */
    Flux<String> streamLevelThree(PreparedHint prepared) {
        if (prepared == null || prepared.userPrompt() == null || prepared.systemPrompt() == null) {
            return Flux.empty();
        }
        return model.streamWithMedia(prepared.userPrompt(), prepared.systemPrompt(), List.of())
                .mapNotNull(chunk -> chunk == null || chunk.getResult() == null || chunk.getResult().getOutput() == null
                        ? null
                        : chunk.getResult().getOutput().getText())
                .filter(text -> !text.isEmpty());
    }

    /**
     * 同一问题从 L1 逐步展开至 L2/L3 时复用短时图谱证据，避免每次重复耗时两跳检索。
     */
    private PythonKnowledgeResponse resolveEvidence(TutorHintRequest request) {
        EvidenceCacheKey key = buildCacheKey(request);
        Instant now = clock.instant();
        CachedEvidence cached = evidenceCache.get(key);
        if (cached != null) {
            if (!cached.expiresAt().isBefore(now)) {
                return cached.response();
            }
            evidenceCache.remove(key, cached);
        }

        PythonKnowledgeResponse response = retrievalEnhancer.retrieve(
                request.question(), request.entities(), request.historyMessages(), request.historyEntities(), true);
        if (hasUsableEvidence(response)) {
            storeEvidence(key, response, now);
        }
        return response;
    }

    private void storeEvidence(EvidenceCacheKey key, PythonKnowledgeResponse response, Instant now) {
        evidenceCache.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
        if (!evidenceCache.containsKey(key) && evidenceCache.size() >= MAX_EVIDENCE_CACHE_ENTRIES) {
            evidenceCache.entrySet().stream()
                    .min(Comparator.comparing(entry -> entry.getValue().expiresAt()))
                    .ifPresent(oldest -> evidenceCache.remove(oldest.getKey(), oldest.getValue()));
        }
        evidenceCache.put(key, new CachedEvidence(response, now.plus(EVIDENCE_CACHE_TTL)));
    }

    private static boolean hasUsableEvidence(PythonKnowledgeResponse response) {
        return response != null && response.hasEvidence()
                && response.triples() != null && !response.triples().isEmpty();
    }

    private static EvidenceCacheKey buildCacheKey(TutorHintRequest request) {
        String normalizedQuestion = normalizeText(request.question());
        return new EvidenceCacheKey(
                normalizedQuestion,
                normalizeList(request.entities()),
                normalizeHistoryMessagesForCache(normalizedQuestion, request.historyMessages()),
                normalizeList(request.historyEntities())
        );
    }

    private static List<String> normalizeHistoryMessagesForCache(String question, List<String> historyMessages) {
        List<String> normalized = new ArrayList<>(normalizeList(historyMessages));
        // L1 -> L2 -> L3 展开期间前端会追加当轮“第N级学习提示：…”及用户追问，剔除后可稳定复用同轮证据。
        boolean removedHint = false;
        while (!normalized.isEmpty() && isProgressiveHintMessage(normalized.get(normalized.size() - 1))) {
            normalized.remove(normalized.size() - 1);
            removedHint = true;
        }
        if (removedHint && !question.isEmpty() && !normalized.isEmpty()
                && normalized.get(normalized.size() - 1).equals(question)) {
            normalized.remove(normalized.size() - 1);
        }
        return List.copyOf(normalized);
    }

    private static boolean isProgressiveHintMessage(String message) {
        return message.startsWith("第1级学习提示：")
                || message.startsWith("第2级学习提示：")
                || message.startsWith("第3级学习提示：");
    }

    private static List<String> normalizeList(List<String> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        return items.stream()
                .map(TutorHintService::normalizeText)
                .filter(item -> !item.isEmpty())
                .toList();
    }

    private static String normalizeText(String value) {
        return value == null ? "" : value.trim();
    }

    private List<TutorHintResponse.HintEvidence> evidence(PythonKnowledgeResponse response) {
        if (response == null || response.triples() == null) {
            return List.of();
        }
        return response.triples().stream().limit(MAX_EVIDENCE)
                .map(triple -> new TutorHintResponse.HintEvidence(triple.subject(), triple.predicate(), triple.object(), triple.score()))
                .toList();
    }

    private String direction(List<TutorHintResponse.HintEvidence> evidence) {
        String subjects = evidence.stream().map(TutorHintResponse.HintEvidence::subject).distinct().limit(3).collect(Collectors.joining("、"));
        return "思考方向：先定位问题涉及的知识点，再观察“谁”和“谁之间有什么关系”。本题可以先从这些实体入手：" + subjects + "。不要急着直接背结论，先判断题目要求的是定义、关系还是处理规则。";
    }

    private String evidenceText(List<TutorHintResponse.HintEvidence> evidence) {
        return "相关课程证据：\n" + evidence.stream()
                .map(item -> "- " + item.subject() + " — " + item.predicate() + " — " + item.object())
                .collect(Collectors.joining("\n"));
    }

    private static final String LEVEL_THREE_SYSTEM_PROMPT = """
            你是高校计算机与软件工程课程助教。只根据给出的课程证据回答问题；证据不足时明确说明，严禁编造证据。
            请使用清晰美观的 Markdown 格式输出适合学习者复习的完整解析：
            - 证据充分时，可依次使用 `### 核心结论`（加粗关键术语与命名规范）与 `### 要点解析`（用 `- ` 分条或 `> ` 引用说明依据与示例，仅使用所给证据中的内容）；
            - 证据不足时，明确说明缺少的知识点，并用列表梳理已有证据中的可复习要点；
            - 控制篇幅简洁准确，不要堆砌无关套话，不要扩展证据之外的事实。
            - 不要使用 LaTeX 数学符号语法（如 $\\to$），流程箭头请直接使用纯文本 →。
            """.strip();

    private static String buildLevelThreeUserPrompt(String question, List<TutorHintResponse.HintEvidence> evidence) {
        String triples = evidence.stream()
                .map(item -> "[" + item.subject() + " | " + item.predicate() + " | " + item.object() + "]")
                .collect(Collectors.joining("\n"));
        return "问题：" + question + "\n课程证据：\n" + triples;
    }

    private String completeAnswer(String userPrompt, String systemPrompt) {
        var response = model.call(userPrompt, systemPrompt);
        String answer = response.getResult().getOutput().getText();
        return answer == null || answer.isBlank() ? "模型没有生成可用解析，请回到课程正文核对。" : answer;
    }

    record PreparedHint(
            String question,
            int level,
            boolean hasEvidence,
            List<TutorHintResponse.HintEvidence> evidence,
            String staticContent,
            boolean nextLevelAvailable,
            String source,
            String userPrompt,
            String systemPrompt
    ) {
        PreparedHint {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }

        TutorHintResponse toResponse(String content) {
            return new TutorHintResponse(question, level, content, hasEvidence, evidence, nextLevelAvailable, source);
        }
    }

    private record EvidenceCacheKey(
            String question,
            List<String> entities,
            List<String> historyMessages,
            List<String> historyEntities
    ) {}

    private record CachedEvidence(PythonKnowledgeResponse response, Instant expiresAt) {}
}
