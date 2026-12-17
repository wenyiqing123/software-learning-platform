package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.agent.AgentJsonHelper;
import edu.wfust.learning.ai.agent.AgentScopeModelFactory;
import edu.wfust.learning.ai.agent.pipeline.Iter2TripleExtractionService.AgentTextInvoker;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * PPT 流水线模型输出 JSON 清洗与提取辅助工具：委托 {@link AgentJsonHelper} 并保留 PPT 业务错误码转换。
 */
final class PptJsonSupport {
    private static final Logger log = LoggerFactory.getLogger(PptJsonSupport.class);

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
            String traceId = MDC.get(TraceHeaders.MDC_KEY);
            Duration effectiveTimeout = timeout == null ? Duration.ofSeconds(60) : timeout;
            try {
                String text = AgentJsonHelper.invokeSingleTurnText(
                        modelFactory, modelSettings, 4096, 2,
                        agentName, sysPrompt, userPrompt, "admin-pipeline", traceId, effectiveTimeout);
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
        return AgentJsonHelper.parseModelJson(mapper, rawText);
    }

    static String cleanText(JsonNode node) {
        return AgentJsonHelper.cleanText(node);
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
        return AgentJsonHelper.truncate(text, maxLen);
    }
}
