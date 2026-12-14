package edu.wfust.learning.ai;

import edu.wfust.learning.ai.LearningGuidanceResponse.StepAdvice;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 面向多源认知诊断最简学习路径的 LLM 循证导学建议生成服务。
 */
@Service
public class LearningGuidanceService {
    static final int GUIDANCE_MAX_TOKENS = 1400;
    private static final int MAX_EVIDENCE = 4;
    private static final Pattern THINK_BLOCK_PATTERN = Pattern.compile("<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern FENCE_PATTERN = Pattern.compile("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_COMMA_PATTERN = Pattern.compile(",\\s*([}\\]])");
    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTERNAL_MEDIA_PATTERN = Pattern.compile("(?:外部|第三方)?(?:教学)?视频(?:教程|链接)?|B站|慕课网|外部教材链接");

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final AiModelClient model;
    private final ObjectMapper objectMapper;

    public LearningGuidanceService(PythonKnowledgeClient knowledgeClient,
                                   @Qualifier("aiModelClient") AiModelClient model,
                                   ObjectMapper objectMapper) {
        this(new KnowledgeRetrievalEnhancer(knowledgeClient), model, objectMapper);
    }

    @Autowired
    public LearningGuidanceService(KnowledgeRetrievalEnhancer retrievalEnhancer,
                                   @Qualifier("aiModelClient") AiModelClient model,
                                   ObjectMapper objectMapper) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.model = model;
        this.objectMapper = objectMapper;
    }

    public LearningGuidanceResponse generate(LearningGuidanceRequest request) {
        List<String> evidenceHighlights = retrieveOptionalEvidence(request.steps());
        String systemPrompt = buildSystemPrompt();
        String userPrompt = buildUserPrompt(request, evidenceHighlights);
        var modelResponse = model.call(userPrompt, systemPrompt, GUIDANCE_MAX_TOKENS);
        String rawText = modelResponse.getResult().getOutput().getText();
        return parseAndSanitize(request, rawText, evidenceHighlights);
    }

    private List<String> retrieveOptionalEvidence(List<LearningGuidanceRequest.StepInput> steps) {
        if (steps == null || steps.isEmpty() || retrievalEnhancer == null) {
            return List.of();
        }
        LearningGuidanceRequest.StepInput primary = steps.getFirst();
        String focusEntity = primary.graphEntity() != null && !primary.graphEntity().isBlank()
                ? primary.graphEntity().trim()
                : primary.knowledgePoint().trim();
        if (focusEntity.isBlank()) {
            return List.of();
        }
        try {
            PythonKnowledgeResponse response = retrievalEnhancer.retrieve(
                    focusEntity, List.of(focusEntity), List.of(), List.of(), true);
            if (response == null || !response.hasEvidence() || response.triples().isEmpty()) {
                return List.of();
            }
            List<String> highlights = new ArrayList<>();
            for (PythonTriple triple : response.triples()) {
                if (triple == null) continue;
                String line = triple.subject() + " — " + triple.predicate() + " — " + triple.object();
                if (!highlights.contains(line)) {
                    highlights.add(line);
                }
                if (highlights.size() >= MAX_EVIDENCE) {
                    break;
                }
            }
            return List.copyOf(highlights);
        } catch (RuntimeException ignored) {
            // 知识图谱桥接离线或无三元组时安静跳过增强支撑，不阻断学习路径导学建议生成
            return List.of();
        }
    }

    private String buildSystemPrompt() {
        return """
                你是计算机与软件工程多学科课程的个性化学习导学助手。请根据给定的学生认知诊断画像、薄弱知识点、图谱先修路径以及平台真实配套学习资源，生成温和、条理清晰且可执行的中文导学建议。
                严格遵守以下要求：
                1. 只输出一个合法、紧凑的 JSON 对象，禁止输出 <think> 标签、Markdown 围栏或任何 JSON 之外的解释文字。
                2. JSON 结构必须包含且仅包含：
                   - "overview": 字符串，说明为什么按此先修顺序组织学习路径（结合当前画像与薄弱前置依赖）。
                   - "stepAdvice": 对象数组，按输入顺序对应每一步，每项包含 {"knowledgePoint":"...","focus":"本步重点与预期目标","resourceTip":"如何利用所给平台资源完成本步"}。
                   - "encouragement": 字符串，一句简洁务实的学习鼓励与验收提示。
                3. 严禁虚构平台之外的参考资料、网址、外部课程或视频资源；只能围绕输入中明确提供的平台学习资源（如课程章节阅读、已发布证据微课、知识图谱探索、专项练习、错题复习、概念闪卡、费曼自检）给建议。
                """.strip();
    }

    private String buildUserPrompt(LearningGuidanceRequest request, List<String> evidenceHighlights) {
        StringBuilder sb = new StringBuilder();
        sb.append("学情画像：").append(request.profileLabel());
        if (request.profileReason() != null && !request.profileReason().isBlank()) {
            sb.append("\n画像依据：").append(request.profileReason().trim());
        }
        if (!request.weakSummary().isEmpty()) {
            sb.append("\n待重点关注知识点：").append(String.join("；", request.weakSummary()));
        }
        if (!request.recentErrorTypes().isEmpty()) {
            sb.append("\n近期未消错高频错因：").append(String.join("、", request.recentErrorTypes()));
        }
        sb.append("\n\n推荐最简学习路径（按拓扑先修顺序）：\n");
        for (int i = 0; i < request.steps().size(); i++) {
            LearningGuidanceRequest.StepInput step = request.steps().get(i);
            String prereqs = step.prerequisites().isEmpty() ? "无前置阻塞" : String.join("、", step.prerequisites());
            String resource = step.recommendedResource() == null || step.recommendedResource().isBlank()
                    ? "课程章节与专项练习" : step.recommendedResource();
            sb.append(i + 1).append(". ")
                    .append(step.knowledgePoint())
                    .append("（当前认知掌握度 ").append(Math.round(step.masteryPercent())).append("%")
                    .append("，角色：").append(step.roleLabel() == null || step.roleLabel().isBlank() ? "路径节点" : step.roleLabel())
                    .append("，先修依赖：").append(prereqs)
                    .append("，匹配平台资源：").append(resource)
                    .append("，建议时长：").append(Math.max(5, step.estimatedMinutes())).append(" 分钟）\n");
        }
        if (!evidenceHighlights.isEmpty()) {
            sb.append("\n可选课程图谱概念关联证据：\n");
            for (String line : evidenceHighlights) {
                sb.append("- ").append(line).append('\n');
            }
        }
        return sb.toString().trim();
    }

    private LearningGuidanceResponse parseAndSanitize(
            LearningGuidanceRequest request,
            String rawText,
            List<String> evidenceHighlights
    ) {
        JsonNode root = tryParseJsonObject(rawText);
        if (root != null && root.isObject()) {
            String overview = sanitizeText(readText(root.get("overview")));
            String encouragement = sanitizeText(readText(root.get("encouragement")));
            List<StepAdvice> stepAdvice = extractStepAdvice(request.steps(), root.get("stepAdvice"));
            if (!overview.isBlank() && !stepAdvice.isEmpty()) {
                if (encouragement.isBlank()) {
                    encouragement = "完成本轮步骤后，点击「完成学习并再诊断」检验掌握度变化并动态调整后续重点。";
                }
                return new LearningGuidanceResponse(overview, stepAdvice, encouragement, "LLM_GROUNDED", evidenceHighlights);
            }
        }
        return buildStructuredFallback(request, evidenceHighlights);
    }

    private List<StepAdvice> extractStepAdvice(List<LearningGuidanceRequest.StepInput> requestedSteps, JsonNode arrayNode) {
        Map<String, StepAdvice> byPoint = new LinkedHashMap<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode node : arrayNode) {
                if (node == null || !node.isObject()) continue;
                String kp = sanitizeText(readText(node.get("knowledgePoint")));
                String focus = sanitizeText(readText(node.get("focus")));
                String tip = sanitizeText(readText(node.get("resourceTip")));
                if (!kp.isBlank() && !focus.isBlank()) {
                    byPoint.putIfAbsent(kp, new StepAdvice(kp, focus, tip));
                }
            }
        }
        List<StepAdvice> ordered = new ArrayList<>();
        for (int i = 0; i < requestedSteps.size(); i++) {
            LearningGuidanceRequest.StepInput step = requestedSteps.get(i);
            StepAdvice matched = byPoint.get(step.knowledgePoint());
            if (matched == null && i < byPoint.size()) {
                matched = new ArrayList<>(byPoint.values()).get(i);
            }
            if (matched != null) {
                String tip = matched.resourceTip().isBlank() ? defaultResourceTip(step) : matched.resourceTip();
                ordered.add(new StepAdvice(step.knowledgePoint(), matched.focus(), tip));
            } else {
                ordered.add(defaultStepAdvice(step));
            }
        }
        return ordered;
    }

    private LearningGuidanceResponse buildStructuredFallback(
            LearningGuidanceRequest request,
            List<String> evidenceHighlights
    ) {
        String chain = request.steps().stream()
                .map(LearningGuidanceRequest.StepInput::knowledgePoint)
                .collect(Collectors.joining(" → "));
        String overview = "依据「" + request.profileLabel() + "」诊断特征，先修拓扑与掌握偏差排序建议按「"
                + chain + "」顺序推进，确保前置概念稳固后再攻克下游薄弱点。";
        List<StepAdvice> stepAdvice = request.steps().stream().map(this::defaultStepAdvice).toList();
        return new LearningGuidanceResponse(
                overview,
                stepAdvice,
                "建议按步完成并触发再诊断，系统将自动移出已达标知识点。",
                "RULE_FALLBACK",
                evidenceHighlights
        );
    }

    private StepAdvice defaultStepAdvice(LearningGuidanceRequest.StepInput step) {
        String prereqs = step.prerequisites().isEmpty()
                ? "打牢基础概念边界"
                : "结合前置「" + String.join("、", step.prerequisites()) + "」理解上下文关联";
        return new StepAdvice(
                step.knowledgePoint(),
                prereqs + "，目标将掌握度提升至 60% 达标线以上。",
                defaultResourceTip(step)
        );
    }

    private String defaultResourceTip(LearningGuidanceRequest.StepInput step) {
        String resource = step.recommendedResource() == null || step.recommendedResource().isBlank()
                ? "课程章节阅读与专项练习" : step.recommendedResource();
        return "使用「" + resource + "」（预计 " + Math.max(5, step.estimatedMinutes()) + " 分钟）。";
    }

    private JsonNode tryParseJsonObject(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String withoutThink = THINK_BLOCK_PATTERN.matcher(rawText).replaceAll("").trim();
        String candidate = stripMarkdownFences(withoutThink);
        JsonNode parsed = readTreeSafe(candidate);
        if (parsed != null && parsed.isObject()) {
            return parsed;
        }
        int start = candidate.indexOf('{');
        int end = candidate.lastIndexOf('}');
        if (start >= 0 && end > start) {
            String slice = candidate.substring(start, end + 1);
            parsed = readTreeSafe(slice);
            if (parsed != null && parsed.isObject()) {
                return parsed;
            }
            String repaired = TRAILING_COMMA_PATTERN.matcher(slice).replaceAll("$1");
            parsed = readTreeSafe(repaired);
            if (parsed != null && parsed.isObject()) {
                return parsed;
            }
        }
        return null;
    }

    private JsonNode readTreeSafe(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private String stripMarkdownFences(String text) {
        Matcher matcher = FENCE_PATTERN.matcher(text);
        return matcher.matches() ? matcher.group(1).trim() : text;
    }

    private String readText(JsonNode node) {
        return node != null && node.isString() ? node.asString().trim() : "";
    }

    private String sanitizeText(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String cleaned = THINK_BLOCK_PATTERN.matcher(text).replaceAll("");
        cleaned = URL_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = EXTERNAL_MEDIA_PATTERN.matcher(cleaned).replaceAll("平台课程资源");
        return cleaned.trim();
    }
}
