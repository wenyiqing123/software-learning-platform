package edu.wfust.learning.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.FaithfulnessGuardSummary;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.StaticDiagnosisItem;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.TripleInput;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.TripleInsight;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeRequest;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeResponse;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.FaithfulnessAuditReport;
import edu.wfust.learning.common.faithfulness.KnowledgeFaithfulnessAuditor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 错题 AI + 知识图谱三元组联合归因分析服务，支持 LLM 超时/异常时的确定性规则兜底。
 */
@Service
public class WrongQuestionAnalyzeService {
    private static final String SYSTEM_PROMPT = """
            你是一名高校计算机与软件工程课程智能学习助教。请根据题目、学生错选选项、静态错因提示以及知识图谱三元组证据，
            输出严格 JSON（不要包含 Markdown 代码块或多余解释），字段如下：
            {
              "errorType": "概念混淆 | 条件遗漏 | 因果颠倒 | 前置知识薄弱",
              "rootCause": "直指学生为何误选该选项的个性剖析（2-3句话）",
              "conceptContrast": "正确概念与误选概念的核心对比辨析",
              "relatedTriples": [
                {"subject": "...", "predicate": "...", "object": "...", "interpretation": "该三元组如何解释本题"}
              ],
              "remediationSteps": ["可执行补救步骤1", "可执行补救步骤2"]
            }
            """;

    private final AiModelClient aiModelClient;
    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final ObjectMapper objectMapper;
    private final AgentScopeProperties properties;

    public WrongQuestionAnalyzeService(
            AiModelClient aiModelClient,
            KnowledgeRetrievalEnhancer retrievalEnhancer
    ) {
        this(aiModelClient, retrievalEnhancer, new ObjectMapper(), new AgentScopeProperties());
    }

    public WrongQuestionAnalyzeService(
            AiModelClient aiModelClient,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            AgentScopeProperties properties
    ) {
        this(aiModelClient, retrievalEnhancer, new ObjectMapper(), properties);
    }

    @Autowired
    public WrongQuestionAnalyzeService(
            AiModelClient aiModelClient,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectProvider<AgentScopeProperties> propertiesProvider
    ) {
        this(
                aiModelClient,
                retrievalEnhancer,
                new ObjectMapper(),
                propertiesProvider == null ? new AgentScopeProperties() : propertiesProvider.getIfAvailable(AgentScopeProperties::new)
        );
    }

    WrongQuestionAnalyzeService(
            AiModelClient aiModelClient,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectMapper objectMapper
    ) {
        this(aiModelClient, retrievalEnhancer, objectMapper, new AgentScopeProperties());
    }

    WrongQuestionAnalyzeService(
            AiModelClient aiModelClient,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectMapper objectMapper,
            AgentScopeProperties properties
    ) {
        this.aiModelClient = aiModelClient;
        this.retrievalEnhancer = retrievalEnhancer;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
    }

    public WrongQuestionAnalyzeResponse analyze(WrongQuestionAnalyzeRequest request) {
        List<TripleInput> triples = resolveTriples(request);
        try {
            String userPrompt = buildUserPrompt(request, triples);
            ChatResponse chatResponse = aiModelClient.call(userPrompt, SYSTEM_PROMPT, 900);
            String rawText = chatResponse != null && chatResponse.getResult() != null
                    && chatResponse.getResult().getOutput() != null
                    ? chatResponse.getResult().getOutput().getText()
                    : null;
            WrongQuestionAnalyzeResponse parsed = parseJsonResponse(rawText, triples);
            if (parsed != null) {
                return applyFaithfulnessGuard(request, parsed, triples);
            }
        } catch (RuntimeException ignored) {
            // LLM 调用超时、不可用或解析失败时平滑降级到规则兜底
        }
        return ruleFallback(request, triples);
    }

    private WrongQuestionAnalyzeResponse applyFaithfulnessGuard(
            WrongQuestionAnalyzeRequest request,
            WrongQuestionAnalyzeResponse parsed,
            List<TripleInput> triples
    ) {
        boolean guardEnabled = properties == null
                || properties.getFaithfulness() == null
                || properties.getFaithfulness().isWrongAnalysisGuardEnabled();
        if (!guardEnabled || triples == null || triples.isEmpty()) {
            return parsed;
        }
        List<EvidenceTripleInput> evidenceInputs = new ArrayList<>(triples.size());
        for (int i = 0; i < triples.size(); i++) {
            TripleInput t = triples.get(i);
            if (t != null && t.subject() != null && !t.subject().isBlank()
                    && t.object() != null && !t.object().isBlank()) {
                evidenceInputs.add(new EvidenceTripleInput(
                        evidenceInputs.size() + 1,
                        t.subject(),
                        t.predicate() == null ? "" : t.predicate(),
                        t.object()
                ));
            }
        }
        if (evidenceInputs.isEmpty()) {
            return parsed;
        }
        String checkText = prepareFactTextForFaithfulnessAudit(parsed.rootCause(), parsed.conceptContrast());
        if (checkText.isBlank()) {
            return parsed;
        }
        FaithfulnessAuditReport report = KnowledgeFaithfulnessAuditor
                .audit(request.questionStem(), checkText, evidenceInputs)
                .orElse(null);
        if (report == null) {
            return parsed;
        }
        if (report.contradictedClaims() > 0) {
            WrongQuestionAnalyzeResponse fallback = ruleFallback(request, triples);
            return new WrongQuestionAnalyzeResponse(
                    fallback.errorType(),
                    fallback.rootCause(),
                    fallback.conceptContrast(),
                    fallback.relatedTriples(),
                    fallback.remediationSteps(),
                    "RULE_FAITHFULNESS_GUARD",
                    new FaithfulnessGuardSummary(
                            "GUARD_FALLBACK",
                            report.symbolicEntailment(),
                            report.contradictedClaims(),
                            evidenceInputs.size(),
                            true
                    )
            );
        }
        return new WrongQuestionAnalyzeResponse(
                parsed.errorType(),
                parsed.rootCause(),
                parsed.conceptContrast(),
                parsed.relatedTriples(),
                parsed.remediationSteps(),
                parsed.source(),
                new FaithfulnessGuardSummary(
                        report.riskLevel(),
                        report.symbolicEntailment(),
                        0,
                        evidenceInputs.size(),
                        false
                )
        );
    }

    private List<TripleInput> resolveTriples(WrongQuestionAnalyzeRequest request) {
        if (request.triples() != null && !request.triples().isEmpty()) {
            return request.triples().stream().limit(6).toList();
        }
        String kp = request.knowledgePointName();
        if (kp == null || kp.isBlank() || retrievalEnhancer == null) {
            return List.of();
        }
        try {
            var retrieved = retrievalEnhancer.retrieve(
                    kp + " " + request.questionStem(),
                    List.of(kp),
                    List.of(),
                    List.of(),
                    true
            );
            if (retrieved != null && retrieved.triples() != null) {
                return retrieved.triples().stream()
                        .limit(6)
                        .map(t -> new TripleInput(t.subject(), t.predicate(), t.object(), t.score()))
                        .toList();
            }
        } catch (RuntimeException ignored) {
            // 图谱服务不可用时继续降级
        }
        return List.of();
    }

    private String buildUserPrompt(WrongQuestionAnalyzeRequest request, List<TripleInput> triples) {
        StringBuilder sb = new StringBuilder();
        sb.append("知识点：").append(nonBlank(request.knowledgePointName(), "未指定")).append("\n");
        sb.append("题干：").append(request.questionStem()).append("\n");
        if (request.options() != null && !request.options().isEmpty()) {
            sb.append("选项：\n");
            for (var opt : request.options()) {
                sb.append("  ").append(opt.key()).append(". ").append(opt.text()).append("\n");
            }
        }
        sb.append("正确答案：").append(joinList(request.correctOptions())).append("\n");
        sb.append("学生错选：").append(joinList(request.wrongOptions())).append("\n");
        if (request.staticDiagnoses() != null && !request.staticDiagnoses().isEmpty()) {
            sb.append("静态选项诊断：\n");
            for (StaticDiagnosisItem d : request.staticDiagnoses()) {
                sb.append("  - 选项 ").append(d.optionKey()).append("：").append(d.rationale()).append("\n");
            }
        }
        if (request.standardExplanation() != null && !request.standardExplanation().isBlank()) {
            sb.append("标准解析：").append(request.standardExplanation()).append("\n");
        }
        if (!triples.isEmpty()) {
            String targetKpNorm = KnowledgeRetrievalEnhancer.normalize(request.knowledgePointName());
            List<TripleInput> correctGroup = new ArrayList<>();
            List<TripleInput> contrastGroup = new ArrayList<>();
            for (TripleInput t : triples) {
                String subjNorm = KnowledgeRetrievalEnhancer.normalize(t.subject());
                if (!targetKpNorm.isEmpty() && (subjNorm.equals(targetKpNorm) || subjNorm.contains(targetKpNorm) || targetKpNorm.contains(subjNorm))) {
                    correctGroup.add(t);
                } else {
                    contrastGroup.add(t);
                }
            }
            Comparator<TripleInput> slotOrder = Comparator.comparingInt(t ->
                    TripleContentOrderingPlanner.classifySlot(
                            new edu.wfust.learning.ai.client.PythonTriple(t.subject(), t.predicate(), t.object(), t.score())
                    ).ordinal());
            correctGroup.sort(slotOrder);
            contrastGroup.sort(slotOrder);
            sb.append("知识图谱三元组证据（relatedTriples 字段必须严格且仅从以下列表选取，严禁编造或改写）：\n");
            if (!correctGroup.isEmpty()) {
                sb.append("【正确概念核心证据组】\n");
                for (TripleInput t : correctGroup) {
                    sb.append("  - (").append(t.subject()).append(", ").append(t.predicate()).append(", ").append(t.object()).append(")\n");
                }
            }
            if (!contrastGroup.isEmpty()) {
                sb.append("【易混干扰项辨析证据组】\n");
                for (TripleInput t : contrastGroup) {
                    sb.append("  - (").append(t.subject()).append(", ").append(t.predicate()).append(", ").append(t.object()).append(")\n");
                }
            }
        } else {
            sb.append("知识图谱三元组证据：当前暂无可用图谱三元组，因此 relatedTriples 必须返回空数组 []，严禁编造或虚构三元组。\n");
        }
        return sb.toString();
    }

    WrongQuestionAnalyzeResponse parseJsonResponse(String rawText, List<TripleInput> fallbackTriples) {
        if (rawText == null || rawText.isBlank()) {
            return null;
        }
        String cleaned = extractJsonObject(rawText.trim());
        if (cleaned == null) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(cleaned);
            String errorType = textOrDefault(root, "errorType", "概念混淆");
            String rootCause = textOrDefault(root, "rootCause", "");
            String conceptContrast = textOrDefault(root, "conceptContrast", "");
            if (rootCause.isBlank()) {
                return null;
            }
            Map<String, TripleInput> whitelist = new LinkedHashMap<>();
            if (fallbackTriples != null) {
                for (TripleInput t : fallbackTriples) {
                    if (t != null && t.subject() != null && !t.subject().isBlank()
                            && t.object() != null && !t.object().isBlank()) {
                        whitelist.putIfAbsent(tripleKey(t.subject(), t.predicate(), t.object()), t);
                    }
                }
            }
            List<TripleInsight> insights = new ArrayList<>();
            if (!whitelist.isEmpty()) {
                JsonNode triplesNode = root.path("relatedTriples");
                Set<String> seenKeys = new LinkedHashSet<>();
                if (triplesNode.isArray()) {
                    for (JsonNode item : triplesNode) {
                        String s = item.path("subject").asText("");
                        String p = item.path("predicate").asText("");
                        String o = item.path("object").asText("");
                        String interp = item.path("interpretation").asText("");
                        String key = tripleKey(s, p, o);
                        TripleInput grounded = whitelist.get(key);
                        if (grounded != null && seenKeys.add(key)) {
                            insights.add(new TripleInsight(
                                    grounded.subject(),
                                    grounded.predicate(),
                                    grounded.object(),
                                    interp.isBlank() ? "支撑本题核心概念关系" : interp
                            ));
                        }
                        if (insights.size() >= 6) {
                            break;
                        }
                    }
                }
                if (insights.isEmpty()) {
                    for (TripleInput t : fallbackTriples.stream().limit(4).toList()) {
                        insights.add(new TripleInsight(t.subject(), t.predicate(), t.object(), "图谱关联证据"));
                    }
                }
            }
            List<String> steps = new ArrayList<>();
            JsonNode stepsNode = root.path("remediationSteps");
            if (stepsNode.isArray()) {
                for (JsonNode step : stepsNode) {
                    String val = step.asText("").trim();
                    if (!val.isBlank()) {
                        steps.add(val);
                    }
                }
            }
            if (steps.isEmpty()) {
                steps.add("先对照知识图谱三元组理清概念边界，再完成 1~2 道同源变式题巩固。");
            }
            return new WrongQuestionAnalyzeResponse(errorType, rootCause, conceptContrast, insights, steps, "LLM");
        } catch (Exception ignored) {
            return null;
        }
    }

    static WrongQuestionAnalyzeResponse ruleFallback(WrongQuestionAnalyzeRequest request, List<TripleInput> triples) {
        String wrongStr = joinList(request.wrongOptions());
        String correctStr = joinList(request.correctOptions());
        String kp = nonBlank(request.knowledgePointName(), "当前知识点");

        String staticRationale = "";
        if (request.staticDiagnoses() != null && !request.staticDiagnoses().isEmpty()) {
            staticRationale = request.staticDiagnoses().stream()
                    .map(d -> "选项 " + d.optionKey() + "：" + d.rationale())
                    .reduce((a, b) -> a + "；" + b)
                    .orElse("");
        }

        String errorType = staticRationale.contains("前置") ? "前置知识薄弱"
                : staticRationale.contains("条件") ? "条件遗漏"
                : "概念混淆";

        StringBuilder rootCause = new StringBuilder();
        rootCause.append("你在本题中误选了 ").append(wrongStr.isBlank() ? "干扰项" : wrongStr)
                .append("，而正确答案为 ").append(correctStr.isBlank() ? "标准选项" : correctStr).append("。");
        if (!staticRationale.isBlank()) {
            rootCause.append(" ").append(staticRationale);
        } else if (request.standardExplanation() != null && !request.standardExplanation().isBlank()) {
            rootCause.append(" 核心依据：").append(request.standardExplanation());
        } else {
            rootCause.append(" 建议回到「").append(kp).append("」的定义与适用边界重新核对。");
        }

        String conceptContrast = request.standardExplanation() != null && !request.standardExplanation().isBlank()
                ? request.standardExplanation()
                : "请对比「" + kp + "」的核心定义与干扰项描述的边界条件，避免将局部特征误认为充要条件。";

        List<TripleInsight> insights = triples == null ? List.of() : triples.stream()
                .limit(5)
                .map(t -> new TripleInsight(
                        t.subject(),
                        t.predicate(),
                        t.object(),
                        "图谱关系「" + t.subject() + " " + t.predicate() + " " + t.object() + "」可用于核对本题判定依据"
                ))
                .toList();

        List<String> steps = List.of(
                "先查看「" + kp + "」的关联三元组与先修概念，确认题干限定条件",
                "完成下方推荐的同源变式题（至少答对 2 次验证）以完成闭环消错"
        );

        return new WrongQuestionAnalyzeResponse(errorType, rootCause.toString(), conceptContrast, insights, steps, "RULE_FALLBACK");
    }

    private static String prepareFactTextForFaithfulnessAudit(String rootCause, String conceptContrast) {
        String combined = (rootCause == null ? "" : rootCause.trim())
                + "。"
                + (conceptContrast == null ? "" : conceptContrast.trim());
        String[] rawClauses = combined.split("[。！？；，,\\n\\r]+");
        List<String> factClauses = new ArrayList<>();
        for (String clause : rawClauses) {
            if (clause == null) {
                continue;
            }
            String trimmed = clause.trim();
            if (trimmed.length() < 6) {
                continue;
            }
            // 过滤归因学生错选心态的子句（如“而你误将其当作不...”“你误选了B”），避免将对误区的复述误判为 AI 事实矛盾
            if (trimmed.matches(".*(?:你误|误将其|误以为|误认为|误把|错选|误选|错以为).*")) {
                continue;
            }
            factClauses.add(trimmed);
        }
        return String.join("。", factClauses);
    }

    private static String extractJsonObject(String text) {
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    private static String textOrDefault(JsonNode root, String field, String fallback) {
        String v = root.path(field).asText("");
        return v.isBlank() ? fallback : v.trim();
    }

    private static String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String joinList(List<String> items) {
        if (items == null || items.isEmpty()) {
            return "";
        }
        return items.stream().filter(Objects::nonNull).reduce((a, b) -> a + "," + b).orElse("");
    }

    private static String tripleKey(String subject, String predicate, String object) {
        return normalizeTriplePart(subject) + "\u0001" + normalizeTriplePart(predicate) + "\u0001" + normalizeTriplePart(object);
    }

    private static String normalizeTriplePart(String part) {
        return part == null ? "" : part.trim().toLowerCase(Locale.ROOT);
    }
}
