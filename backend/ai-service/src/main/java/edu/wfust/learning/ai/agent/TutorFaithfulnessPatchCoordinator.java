package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteView;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 协作者：承载流式回答后置 KG-FVA 核校的 faithfulness_patch 触发判断与有界局部修订建议生成，
 * 从超长类 TutorAgentOrchestrator 中剥离以提升可维护性（零外部行为变更）。
 */
final class TutorFaithfulnessPatchCoordinator {
    private TutorFaithfulnessPatchCoordinator() {
    }

    static boolean shouldEmitStreamFaithfulnessPatch(
            AgentScopeProperties properties,
            StudentRequestContext reqCtx,
            FaithfulnessModels.FaithfulnessAuditReport report
    ) {
        if (properties == null || !properties.getFaithfulness().isStreamPatchEnabled()
                || report == null || reqCtx == null) {
            return false;
        }
        boolean lowSupportOrContradiction = report.contradictedClaims() > 0
                || FaithfulnessModels.RISK_CONTRADICTION_ALERT.equals(report.riskLevel())
                || (report.unsupportedClaims() > 0 && report.netFidelity() < 0.75);
        if (!lowSupportOrContradiction) {
            return false;
        }
        if (reqCtx.remainingTimeout().toMillis() <= properties.getFaithfulness().getStreamPatchMinRemainingMs()) {
            return false;
        }
        IntentRouteView routeView = reqCtx.intentRouteView();
        if (routeView != null) {
            String intentCode = routeView.intent();
            if ("DOC_AUTHORING".equals(intentCode)
                    || "LOCAL_FILE_INSPECT".equals(intentCode)
                    || "STUDY_ACTION_HITL".equals(intentCode)) {
                return false;
            }
        }
        return true;
    }

    static AnswerResponse.FaithfulnessPatchView generateStreamFaithfulnessPatch(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            ModelSettings modelSettings,
            AnswerRequest request,
            StudentRequestContext reqCtx,
            String verifiedAnswer,
            FaithfulnessModels.FaithfulnessAuditReport report
    ) {
        long startNanos = System.nanoTime();
        String triggerReason = report.contradictedClaims() > 0
                ? "CONTRADICTED_CLAIM"
                : "LOW_SUPPORT_CLAIM";
        List<Integer> citedIndices = report.claimVerdicts().stream()
                .filter(v -> v != null && (FaithfulnessModels.STATUS_CONTRADICTED.equals(v.status())
                        || FaithfulnessModels.STATUS_UNSUPPORTED.equals(v.status())))
                .map(FaithfulnessModels.ClaimVerdict::matchedTripleIndex)
                .filter(idx -> idx != null && idx > 0)
                .distinct()
                .limit(6)
                .toList();
        try {
            if (modelSettings != null && modelSettings.configured() && modelFactory != null) {
                long remainingMs = reqCtx.remainingTimeout().toMillis();
                long timeoutMs = Math.max(1000L, Math.min(remainingMs - 500L,
                        properties.getFaithfulness().getStreamPatchTimeoutMs()));
                String sysPrompt = "你是课程知识图谱证据核校助手。请严格根据给定三元组证据，针对原回答中的冲突或证据不足陈述输出 JSON 修订建议（不要输出 Markdown 代码围栏，不要编造未提供事实）："
                        + "{\"summary\":\"一句话核校摘要\",\"suggestedRevision\":\"修订后的精简正确表述（保留[序号]）\",\"correctedClaims\":[\"逐条修正说明\"]}。";
                StringBuilder userPrompt = new StringBuilder();
                userPrompt.append("【问题】").append(sanitizePatchText(request == null ? "" : request.effectiveQuestion(), 240)).append('\n');
                userPrompt.append("【问题声明摘要】\n");
                for (String w : report.warningSummaries()) {
                    userPrompt.append("- ").append(sanitizePatchText(w, 160)).append('\n');
                }
                userPrompt.append("【可用图谱三元组证据】\n");
                List<PythonTriple> triples = reqCtx.allowedTriples();
                for (int i = 0; i < Math.min(8, triples.size()); i++) {
                    PythonTriple t = triples.get(i);
                    userPrompt.append('[').append(i + 1).append("] ")
                            .append(sanitizePatchText(t.subject(), 60)).append(" — ")
                            .append(sanitizePatchText(t.predicate(), 40)).append(" — ")
                            .append(sanitizePatchText(t.object(), 60)).append('\n');
                }
                userPrompt.append("【原回答节选】").append(sanitizePatchText(verifiedAnswer, 500));
                String raw = AgentJsonHelper.invokeSingleTurnText(
                        modelFactory,
                        modelSettings,
                        512,
                        1,
                        "FaithfulnessPatchAdvisor",
                        sysPrompt,
                        userPrompt.toString(),
                        reqCtx.userId(),
                        reqCtx.rawSessionId(),
                        Duration.ofMillis(timeoutMs)
                );
                JsonNode node = AgentJsonHelper.parseModelJson(JsonMapper.builder().build(), raw);
                if (node != null && node.isObject()) {
                    String summary = sanitizePatchText(node.path("summary").asText(""), 160);
                    String suggested = sanitizePatchText(node.path("suggestedRevision").asText(""), 420);
                    List<String> corrected = new ArrayList<>();
                    if (node.path("correctedClaims").isArray()) {
                        for (JsonNode item : node.path("correctedClaims")) {
                            String line = sanitizePatchText(item.asText(""), 180);
                            if (!line.isBlank() && corrected.size() < 4) {
                                corrected.add(line);
                            }
                        }
                    }
                    if (!summary.isBlank() || !suggested.isBlank()) {
                        return new AnswerResponse.FaithfulnessPatchView(
                                "READY",
                                triggerReason,
                                summary.isBlank() ? "已生成图谱证据核校建议" : summary,
                                suggested,
                                corrected,
                                citedIndices,
                                elapsedMs(startNanos),
                                true
                        );
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 模型核校建议失败或超时时安全回退为确定性规则建议，绝不阻塞主 SSE 终态
        }
        List<String> ruleWarnings = report.warningSummaries().stream()
                .map(w -> sanitizePatchText(w, 160))
                .filter(w -> !w.isBlank())
                .limit(4)
                .toList();
        return new AnswerResponse.FaithfulnessPatchView(
                "RULE_FALLBACK",
                triggerReason,
                report.contradictedClaims() > 0
                        ? "检测到与图谱三元组冲突的陈述，建议对照对应引文核查方向与否定条件。"
                        : "部分陈述缺少充分图谱支撑，建议点击「按图谱证据修订」重新作答。",
                "",
                ruleWarnings,
                citedIndices,
                elapsedMs(startNanos),
                false
        );
    }

    static String sanitizePatchText(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubAssistantOutput(raw));
        String cleaned = scrubbed == null ? "" : scrubbed.strip().replaceAll("\\s+", " ");
        return cleaned.length() <= maxLen ? cleaned : cleaned.substring(0, maxLen).strip();
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
