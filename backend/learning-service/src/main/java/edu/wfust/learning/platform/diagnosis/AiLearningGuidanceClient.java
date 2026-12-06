package edu.wfust.learning.platform.diagnosis;

import edu.wfust.learning.platform.config.TraceIdFilter;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GuidanceResult;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.GuidanceStepAdvice;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.PathNodePlan;
import edu.wfust.learning.platform.diagnosis.DiagnosisModels.ProfileResult;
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
import java.util.stream.Collectors;

/**
 * 调用 ai-service 生成循证自然语言导学建议；服务不可达或超时时自动启用确定性规则解释兜底。
 */
@Component
public class AiLearningGuidanceClient {
    private static final Logger log = LoggerFactory.getLogger(AiLearningGuidanceClient.class);
    private final RestClient client;

    public AiLearningGuidanceClient(String baseUrl) {
        this(baseUrl, Duration.ofSeconds(3), Duration.ofSeconds(60));
    }

    @Autowired
    public AiLearningGuidanceClient(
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

    AiLearningGuidanceClient(RestClient customClient) {
        this.client = customClient;
    }

    public GuidanceResult generate(
            String authorization,
            ProfileResult profile,
            List<PathNodePlan> steps,
            List<PathNodePlan> rankedWeakNodes
    ) {
        return generate(authorization, profile, steps, rankedWeakNodes, List.of());
    }

    public GuidanceResult generate(
            String authorization,
            ProfileResult profile,
            List<PathNodePlan> steps,
            List<PathNodePlan> rankedWeakNodes,
            List<String> recentErrorTypes
    ) {
        List<String> safeErrors = recentErrorTypes == null ? List.of() : recentErrorTypes;
        if (steps == null || steps.isEmpty()) {
            return deterministicFallback(profile, List.of(), safeErrors);
        }
        if (authorization == null || authorization.isBlank()) {
            return deterministicFallback(profile, steps, safeErrors);
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("profileLabel", profile.profileLabel());
            payload.put("profileReason", profile.reason());
            payload.put("steps", steps.stream().map(step -> {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("knowledgePoint", step.name());
                item.put("graphEntity", step.graphEntity());
                item.put("masteryPercent", step.thetaPercent());
                item.put("roleLabel", step.roleLabel());
                item.put("prerequisites", step.prerequisiteNames());
                item.put("recommendedResource", step.recommendedResource());
                item.put("estimatedMinutes", step.estimatedMinutes());
                return item;
            }).toList());
            payload.put("weakSummary", rankedWeakNodes.stream()
                    .limit(4)
                    .map(w -> w.name() + " (" + Math.round(w.thetaPercent()) + "%)")
                    .toList());
            if (!safeErrors.isEmpty()) {
                payload.put("recentErrorTypes", safeErrors);
            }

            Map<String, Object> response = client.post()
                    .uri("/api/ai/learning-guidance")
                    .header("Authorization", authorization)
                    .body(payload)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() { });

            GuidanceResult parsed = parseRemoteResponse(response, steps);
            return parsed != null ? parsed : deterministicFallback(profile, steps, safeErrors);
        } catch (RestClientException | IllegalStateException ex) {
            log.warn("认知诊断导学 AI 调用失败，已启用 RULE_FALLBACK 兜底：{}", ex.getMessage());
            return deterministicFallback(profile, steps, safeErrors);
        }
    }

    public static GuidanceResult deterministicFallback(ProfileResult profile, List<PathNodePlan> steps) {
        return deterministicFallback(profile, steps, List.of());
    }

    public static GuidanceResult deterministicFallback(ProfileResult profile, List<PathNodePlan> steps, List<String> recentErrorTypes) {
        if (steps == null || steps.isEmpty()) {
            return new GuidanceResult(
                    profile != null ? profile.reason() : "当前暂无需要补齐的薄弱路径节点，可按课程进度继续保持复习。",
                    List.of(),
                    "完成本阶段练习或复习后，可再次刷新诊断观察变化。",
                    "RULE_FALLBACK",
                    List.of()
            );
        }
        String chainText = steps.stream().map(PathNodePlan::name).collect(Collectors.joining(" → "));
        String errorHint = (recentErrorTypes != null && !recentErrorTypes.isEmpty())
                ? " 请重点防范近期未消错高频错因：" + String.join("、", recentErrorTypes) + "。"
                : "";
        String overview = "当前识别为「" + profile.profileLabel() + "」。" + profile.reason()
                + " 系统依据先修拓扑合规与路径最简原则，为你规划了「" + chainText + "」"
                + steps.size() + " 步导学路径（先补未达标前置，再集中攻克核心薄弱点）。" + errorHint;
        List<GuidanceStepAdvice> adviceList = new ArrayList<>();
        for (PathNodePlan step : steps) {
            String focus;
            if (!step.prerequisiteNames().isEmpty()) {
                focus = "结合前置「" + String.join("、", step.prerequisiteNames())
                        + "」，将「" + step.name() + "」当前掌握度（" + Math.round(step.thetaPercent())
                        + "%）提升至 60% 达标线以上。";
            } else {
                focus = "聚焦「" + step.name() + "」核心定义与边界辨析，当前掌握度 "
                        + Math.round(step.thetaPercent()) + "%，目标突破 60% 稳固线。";
            }
            String tip = "建议通过「" + step.recommendedResource() + "」开展约 "
                    + step.estimatedMinutes() + " 分钟针对性学习。";
            adviceList.add(new GuidanceStepAdvice(step.name(), focus, tip));
        }
        return new GuidanceResult(
                overview,
                adviceList,
                "说明：当前使用平台确定性规则引擎生成导学建议，完成路径学习后点击「完成学习并再诊断」即可对比提升成效。",
                "RULE_FALLBACK",
                List.of()
        );
    }

    @SuppressWarnings("unchecked")
    private GuidanceResult parseRemoteResponse(Map<String, Object> response, List<PathNodePlan> steps) {
        if (response == null) return null;
        String overview = asText(response.get("overview"));
        if (overview.isBlank()) return null;
        String encouragement = asText(response.get("encouragement"));
        if (encouragement.isBlank()) {
            encouragement = "完成本轮学习后请执行再诊断，系统将动态更新你的薄弱点与后续强化建议。";
        }
        List<GuidanceStepAdvice> stepAdvice = new ArrayList<>();
        Object rawSteps = response.get("stepAdvice");
        if (rawSteps instanceof List<?> items) {
            for (Object item : items) {
                if (item instanceof Map<?, ?> map) {
                    String kp = asText(map.get("knowledgePoint"));
                    String focus = asText(map.get("focus"));
                    String tip = asText(map.get("resourceTip"));
                    if (!kp.isBlank() && !focus.isBlank()) {
                        stepAdvice.add(new GuidanceStepAdvice(kp, focus, tip));
                    }
                }
            }
        }
        if (stepAdvice.isEmpty()) {
            for (PathNodePlan step : steps) {
                stepAdvice.add(new GuidanceStepAdvice(
                        step.name(),
                        "围绕「" + step.name() + "」关键考点提升至 60% 达标线。",
                        "点击前往「" + step.recommendedResource() + "」（约 " + step.estimatedMinutes() + " 分钟）。"
                ));
            }
        }
        List<String> highlights = new ArrayList<>();
        Object rawEvidence = response.get("evidenceHighlights");
        if (rawEvidence instanceof List<?> evList) {
            for (Object ev : evList) {
                String text = asText(ev);
                if (!text.isBlank()) highlights.add(text);
            }
        }
        String source = asText(response.get("source"));
        return new GuidanceResult(
                overview,
                stepAdvice,
                encouragement,
                source.isBlank() ? "LLM_GROUNDED" : source,
                highlights
        );
    }

    private static String asText(Object obj) {
        return obj == null ? "" : String.valueOf(obj).trim();
    }
}
