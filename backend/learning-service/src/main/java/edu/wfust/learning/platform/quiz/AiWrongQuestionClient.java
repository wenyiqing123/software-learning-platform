package edu.wfust.learning.platform.quiz;

import edu.wfust.learning.platform.config.TraceIdFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 ai-service 进行错题 AI+三元组归因分析；超时或不可用时平滑降级为 RULE_FALLBACK。
 */
@Component
public class AiWrongQuestionClient {
    private static final Logger log = LoggerFactory.getLogger(AiWrongQuestionClient.class);
    private final RestClient client;

    public AiWrongQuestionClient(String baseUrl) {
        this(baseUrl, Duration.ofSeconds(3), Duration.ofSeconds(60));
    }

    @Autowired
    public AiWrongQuestionClient(
            @Value("${ai.service.base-url:http://127.0.0.1:8082}") String baseUrl,
            @Value("${ai.service.connect-timeout:3s}") Duration connectTimeout,
            @Value("${ai.service.read-timeout:60s}") Duration readTimeout
    ) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor(TraceIdFilter.tracePropagationInterceptor())
                .build();
    }

    AiWrongQuestionClient(RestClient customClient) {
        this.client = customClient;
    }

    public AnalyzeResult analyze(
            String authorization,
            String questionStem,
            List<QuizService.OptionView> options,
            List<String> correctOptions,
            List<String> wrongOptions,
            String standardExplanation,
            List<StaticDiagnosis> staticDiagnoses,
            String knowledgePointName,
            List<TripleEvidence> triples
    ) {
        if (authorization == null || authorization.isBlank()) {
            return ruleFallback(wrongOptions, correctOptions, standardExplanation, staticDiagnoses, knowledgePointName, triples);
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("questionStem", questionStem);
            payload.put("options", options == null ? List.of() : options.stream()
                    .map(o -> Map.of("key", o.key(), "text", o.text()))
                    .toList());
            payload.put("correctOptions", correctOptions == null ? List.of() : correctOptions);
            payload.put("wrongOptions", wrongOptions == null ? List.of() : wrongOptions);
            payload.put("standardExplanation", standardExplanation == null ? "" : standardExplanation);
            payload.put("staticDiagnoses", staticDiagnoses == null ? List.of() : staticDiagnoses.stream()
                    .map(d -> Map.of("optionKey", d.optionKey(), "rationale", d.rationale()))
                    .toList());
            payload.put("knowledgePointName", knowledgePointName == null ? "" : knowledgePointName);
            payload.put("triples", triples == null ? List.of() : triples.stream()
                    .map(t -> Map.of("subject", t.subject(), "predicate", t.predicate(), "object", t.object(), "score", t.score()))
                    .toList());

            Map<String, Object> response = client.post()
                    .uri("/api/ai/wrong-question/analyze")
                    .header("Authorization", authorization)
                    .body(payload)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() { });

            AnalyzeResult parsed = parseResponse(response);
            if (parsed != null) {
                return parsed;
            }
        } catch (RestClientException | IllegalStateException ex) {
            log.warn("错题 AI 归因调用失败，已启用 RULE_FALLBACK 兜底：{}", ex.getMessage());
        }
        return ruleFallback(wrongOptions, correctOptions, standardExplanation, staticDiagnoses, knowledgePointName, triples);
    }

    @SuppressWarnings("unchecked")
    private AnalyzeResult parseResponse(Map<String, Object> response) {
        if (response == null) return null;
        String rootCause = asString(response.get("rootCause"));
        if (rootCause.isBlank()) return null;
        String errorType = asString(response.get("errorType"));
        if (errorType.isBlank()) errorType = "概念混淆";
        String conceptContrast = asString(response.get("conceptContrast"));
        String source = asString(response.get("source"));
        if (source.isBlank()) source = "LLM";

        List<TripleInsight> relatedTriples = new ArrayList<>();
        Object rawTriples = response.get("relatedTriples");
        if (rawTriples instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    String s = asString(map.get("subject"));
                    String p = asString(map.get("predicate"));
                    String o = asString(map.get("object"));
                    String interp = asString(map.get("interpretation"));
                    if (!s.isBlank() && !o.isBlank()) {
                        relatedTriples.add(new TripleInsight(s, p, o, interp.isBlank() ? "支撑本题概念关系" : interp));
                    }
                }
            }
        }

        List<String> steps = new ArrayList<>();
        Object rawSteps = response.get("remediationSteps");
        if (rawSteps instanceof List<?> list) {
            for (Object item : list) {
                String val = asString(item);
                if (!val.isBlank()) steps.add(val);
            }
        }
        if (steps.isEmpty()) {
            steps.add("对照知识图谱三元组核对概念边界，并完成同源变式题验证。");
        }
        return new AnalyzeResult(errorType, rootCause, conceptContrast, relatedTriples, steps, source);
    }

    public static AnalyzeResult ruleFallback(
            List<String> wrongOptions,
            List<String> correctOptions,
            String standardExplanation,
            List<StaticDiagnosis> staticDiagnoses,
            String knowledgePointName,
            List<TripleEvidence> triples
    ) {
        String wrongStr = wrongOptions == null ? "" : String.join(",", wrongOptions);
        String correctStr = correctOptions == null ? "" : String.join(",", correctOptions);
        String kp = (knowledgePointName == null || knowledgePointName.isBlank()) ? "当前知识点" : knowledgePointName;

        String staticRationale = "";
        if (staticDiagnoses != null && !staticDiagnoses.isEmpty()) {
            staticRationale = staticDiagnoses.stream()
                    .map(d -> "选项 " + d.optionKey() + "：" + d.rationale())
                    .reduce((a, b) -> a + "；" + b)
                    .orElse("");
        }

        String errorType = staticRationale.contains("前置") ? "前置知识薄弱"
                : staticRationale.contains("条件") ? "条件遗漏"
                : "概念混淆";

        StringBuilder rootCause = new StringBuilder();
        rootCause.append("你在本题中误选了 ").append(wrongStr.isBlank() ? "干扰项" : wrongStr)
                .append("，正确答案为 ").append(correctStr.isBlank() ? "标准选项" : correctStr).append("。");
        if (!staticRationale.isBlank()) {
            rootCause.append(" ").append(staticRationale);
        } else if (standardExplanation != null && !standardExplanation.isBlank()) {
            rootCause.append(" 核心依据：").append(standardExplanation);
        } else {
            rootCause.append(" 建议回到「").append(kp).append("」的定义与适用边界重新核对。");
        }

        String conceptContrast = (standardExplanation != null && !standardExplanation.isBlank())
                ? standardExplanation
                : "请对比「" + kp + "」的核心定义与干扰项描述的边界条件。";

        List<TripleInsight> insights = triples == null ? List.of() : triples.stream()
                .limit(5)
                .map(t -> new TripleInsight(
                        t.subject(), t.predicate(), t.object(),
                        "图谱关系「" + t.subject() + " " + t.predicate() + " " + t.object() + "」可用于核对本题判定依据"
                ))
                .toList();

        List<String> steps = List.of(
                "先查看「" + kp + "」的关联三元组与先修概念，确认题干限定条件",
                "完成下方推荐的同源变式题（至少答对 2 次验证）以完成闭环消错"
        );
        return new AnalyzeResult(errorType, rootCause.toString(), conceptContrast, insights, steps, "RULE_FALLBACK");
    }

    private static String asString(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    public record StaticDiagnosis(String optionKey, String rationale) { }

    public record TripleEvidence(String subject, String predicate, String object, double score) { }

    public record TripleInsight(String subject, String predicate, String object, String interpretation) { }

    public record AnalyzeResult(
            String errorType,
            String rootCause,
            String conceptContrast,
            List<TripleInsight> relatedTriples,
            List<String> remediationSteps,
            String source
    ) { }
}
