package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.model.Model;
import org.slf4j.MDC;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AgentScope 结构化文本/JSON 模型调用与清洗共享辅助工具：
 * 统一剥离思考标签（&lt;think&gt;）、Markdown 代码围栏与尾随逗号，复用 DeepSeekFormatter 装配模型。
 */
public final class AgentJsonHelper {
    private static final Pattern THINK_BLOCK_PATTERN =
            Pattern.compile("<think>[\\s\\S]*?</think>", Pattern.CASE_INSENSITIVE);
    private static final Pattern FENCE_PATTERN =
            Pattern.compile("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_COMMA_PATTERN =
            Pattern.compile(",\\s*([}\\]])");

    private AgentJsonHelper() {
    }

    public static String invokeSingleTurnText(
            AgentScopeModelFactory modelFactory,
            ModelSettings modelSettings,
            int minMaxTokens,
            int maxIters,
            String agentName,
            String sysPrompt,
            String userPrompt,
            String userId,
            String sessionId,
            Duration timeout
    ) {
        if (modelSettings == null || !modelSettings.configured() || modelFactory == null) {
            throw new IllegalStateException("MODEL_NOT_CONFIGURED");
        }
        Model model = modelFactory.createStructuredModel(false, minMaxTokens);
        ReActAgent agent = ReActAgent.builder()
                .name(agentName)
                .sysPrompt(sysPrompt)
                .model(model)
                .maxIters(Math.max(1, maxIters))
                .middlewares(List.of(new EvidenceAndAntiCheatMiddleware()))
                .build();
        String traceId = MDC.get(TraceHeaders.MDC_KEY);
        RuntimeContext rc = RuntimeContext.builder()
                .userId(userId == null || userId.isBlank() ? "system-agent" : userId)
                .sessionId(sessionId != null && !sessionId.isBlank()
                        ? sessionId
                        : (traceId != null && !traceId.isBlank() ? traceId : "structured-call"))
                .build();
        Msg taskMsg = new UserMessage(List.of(TextBlock.builder().text(userPrompt).build()));
        Duration effectiveTimeout = timeout == null ? Duration.ofSeconds(10) : timeout;
        Msg reply = agent.call(List.of(taskMsg), rc).block(effectiveTimeout);
        return reply == null ? "" : reply.getTextContent();
    }

    public static JsonNode parseModelJson(ObjectMapper mapper, String rawText) {
        if (mapper == null || rawText == null || rawText.isBlank()) {
            return null;
        }
        String withoutThink = THINK_BLOCK_PATTERN.matcher(rawText).replaceAll("").trim();
        // 兜底处理小模型在低 maxTokens 预算下输出未闭合 <think> 块导致的 JSON 解析全量失败
        int unclosedThink = withoutThink.toLowerCase(java.util.Locale.ROOT).indexOf("<think>");
        if (unclosedThink >= 0) {
            String prefix = withoutThink.substring(0, unclosedThink).trim();
            String tail = withoutThink.substring(unclosedThink + 7).trim();
            String tailSliced = sliceBalancedJson(stripMarkdownFences(tail));
            if (tailSliced != null) {
                withoutThink = tailSliced;
            } else {
                withoutThink = prefix;
            }
        }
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

    public static String cleanText(JsonNode node) {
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

    public static String truncate(String text, int maxLen) {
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
