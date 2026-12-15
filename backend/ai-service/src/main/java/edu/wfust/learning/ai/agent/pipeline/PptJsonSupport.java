package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.agent.AgentScopeModelFactory;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.pipeline.Iter2TripleExtractionService.AgentTextInvoker;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.Model;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PPT 流水线模型输出 JSON 清洗与提取辅助工具：
 * 自动剥离思考标签（&lt;think&gt;）、Markdown 代码围栏、多余尾随逗号，并在出口统一脱敏；
 * 同时提供统一的 ReActAgent 结构化文本调用器构造入口。
 */
final class PptJsonSupport {
    private static final Logger log = LoggerFactory.getLogger(PptJsonSupport.class);
    private static final Pattern THINK_BLOCK_PATTERN =
            Pattern.compile("<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern FENCE_PATTERN =
            Pattern.compile("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_COMMA_PATTERN =
            Pattern.compile(",\\s*([}\\]])");

    private PptJsonSupport() {
    }

    static AgentTextInvoker createReActAgentInvoker(
            AgentScopeModelFactory modelFactory,
            ModelSettings modelSettings,
            String unconfiguredMessage,
            String failureCode,
            String failureMessage
    ) {
        return (agentName, sysPrompt, userPrompt, timeout) -> {
            if (modelSettings == null || !modelSettings.configured() || modelFactory == null) {
                String msg = modelSettings != null && modelSettings.configurationError() != null
                        ? modelSettings.configurationError()
                        : unconfiguredMessage;
                throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "MODEL_NOT_CONFIGURED", msg, false);
            }
            Model model = modelFactory.createStructuredModel(false, 4096);
            ReActAgent agent = ReActAgent.builder()
                    .name(agentName)
                    .sysPrompt(sysPrompt)
                    .model(model)
                    .maxIters(2)
                    .middlewares(List.of(new EvidenceAndAntiCheatMiddleware()))
                    .build();
            String traceId = MDC.get(TraceHeaders.MDC_KEY);
            RuntimeContext rc = RuntimeContext.builder()
                    .userId("admin-pipeline")
                    .sessionId(traceId != null && !traceId.isBlank() ? traceId : "ppt-pipeline")
                    .build();
            Msg taskMsg = new UserMessage(List.of(TextBlock.builder().text(userPrompt).build()));
            Duration effectiveTimeout = timeout == null ? Duration.ofSeconds(60) : timeout;
            try {
                Msg reply = agent.call(List.of(taskMsg), rc).block(effectiveTimeout);
                String text = reply == null ? "" : reply.getTextContent();
                if (text == null || text.isBlank()) {
                    throw AiFailure.modelEmpty();
                }
                return text;
            } catch (AiFailure known) {
                throw known;
            } catch (RuntimeException ex) {
                log.warn("{} agent invocation failed [traceId={}]: {}", agentName, traceId, ex.getMessage());
                throw new AiFailure(HttpStatus.BAD_GATEWAY, failureCode, failureMessage, true, ex);
            }
        };
    }

    static JsonNode parseModelJson(ObjectMapper mapper, String rawText) {
        if (mapper == null || rawText == null || rawText.isBlank()) {
            return null;
        }
        String withoutThink = THINK_BLOCK_PATTERN.matcher(rawText).replaceAll("").trim();
        String candidate = stripMarkdownFences(withoutThink);
        JsonNode direct = readTreeSafe(mapper, candidate);
        if (direct != null && (direct.isObject() || direct.isArray())) {
            return direct;
        }
        String sliced = sliceBalancedJson(candidate);
        if (sliced != null) {
            JsonNode parsed = readTreeSafe(mapper, sliced);
            if (parsed != null && (parsed.isObject() || parsed.isArray())) {
                return parsed;
            }
            String repaired = TRAILING_COMMA_PATTERN.matcher(sliced).replaceAll("$1");
            parsed = readTreeSafe(mapper, repaired);
            if (parsed != null && (parsed.isObject() || parsed.isArray())) {
                return parsed;
            }
        }
        return null;
    }

    static String cleanText(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        String raw;
        if (node.isString()) {
            raw = node.asString();
        } else if (node.isNumber() || node.isBoolean()) {
            raw = node.toString();
        } else {
            return "";
        }
        return EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw).trim();
    }

    static List<String> cleanStringList(JsonNode arrayNode, int maxItems, int maxCharsPerItem) {
        if (arrayNode == null || !arrayNode.isArray()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (JsonNode item : arrayNode) {
            String val = cleanText(item);
            if (!val.isBlank()) {
                String bounded = truncate(val, maxCharsPerItem);
                if (!out.contains(bounded)) {
                    out.add(bounded);
                    if (out.size() >= maxItems) {
                        break;
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    static String truncate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (trimmed.length() <= maxLen) {
            return trimmed;
        }
        return trimmed.substring(0, maxLen).trim();
    }

    private static JsonNode readTreeSafe(ObjectMapper mapper, String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(text);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static String stripMarkdownFences(String text) {
        Matcher matcher = FENCE_PATTERN.matcher(text);
        if (matcher.matches()) {
            return matcher.group(1).trim();
        }
        int firstFence = text.indexOf("```");
        int lastFence = text.lastIndexOf("```");
        if (firstFence >= 0 && lastFence > firstFence + 3) {
            String inner = text.substring(firstFence + 3, lastFence).trim();
            if (inner.regionMatches(true, 0, "json", 0, 4)) {
                inner = inner.substring(4).trim();
            }
            return inner;
        }
        return text;
    }

    private static String sliceBalancedJson(String text) {
        int objStart = text.indexOf('{');
        int arrStart = text.indexOf('[');
        int start;
        char openChar;
        char closeChar;
        if (objStart >= 0 && (arrStart < 0 || objStart < arrStart)) {
            start = objStart;
            openChar = '{';
            closeChar = '}';
        } else if (arrStart >= 0) {
            start = arrStart;
            openChar = '[';
            closeChar = ']';
        } else {
            return null;
        }
        int end = text.lastIndexOf(closeChar);
        if (end > start && text.indexOf(openChar) == start) {
            return text.substring(start, end + 1);
        }
        return null;
    }
}
