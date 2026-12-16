package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.ModelSettings;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import io.agentscope.extensions.model.openai.compat.deepseek.DeepSeekFormatter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 延迟按需创建 AgentScope ChatModel；确保在未配置 OPENAI_API_KEY 时 Spring 上下文仍可正常启动，
 * 并对 DeepSeek 兼容接口自动启用 DeepSeekFormatter 与 nativeStructuredOutputWithTools(false)。
 */
@Component
public class AgentScopeModelFactory {
    private final ModelSettings settings;
    private final Model customModel;

    @Autowired
    public AgentScopeModelFactory(ModelSettings settings) {
        this(settings, null);
    }

    AgentScopeModelFactory(ModelSettings settings, Model customModel) {
        this.settings = settings;
        this.customModel = customModel;
    }

    public static AgentScopeModelFactory forTesting(ModelSettings settings, Model customModel) {
        return new AgentScopeModelFactory(settings, customModel);
    }

    public Model createChatModel(boolean streaming) {
        return createStructuredModel(streaming, 1024);
    }

    public Model createStructuredModel(boolean streaming, int minMaxTokens) {
        if (customModel != null) {
            return customModel;
        }
        settings.requireConfigured();
        GenerateOptions options = GenerateOptions.builder()
                .temperature(settings.temperature())
                .maxTokens(Math.max(settings.maxTokens(), Math.max(256, minMaxTokens)))
                .executionConfig(ExecutionConfig.builder()
                        .timeout(settings.httpTimeout())
                        .maxAttempts(1)
                        .retryOn(err -> !edu.wfust.learning.ai.AiFailure.isToolCallingUnsupported(err))
                        .build())
                .build();
        OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                .apiKey(settings.apiKey())
                .baseUrl(settings.baseUrl())
                .modelName(settings.model())
                .stream(streaming)
                .generateOptions(options)
                // 防止 DeepSeek / OpenAI 兼容模型同时收到 response_format 与 tools 时跳过工具调用
                .nativeStructuredOutputWithTools(false)
                .supportsToolChoiceSpecific(false);
        if (isDeepSeekEndpoint(settings.baseUrl(), settings.model())) {
            builder.formatter(new DeepSeekFormatter());
        }
        return builder.build();
    }

    static boolean isDeepSeekEndpoint(String baseUrl, String modelName) {
        String combined = ((baseUrl == null ? "" : baseUrl) + " " + (modelName == null ? "" : modelName))
                .toLowerCase(Locale.ROOT);
        return combined.contains("deepseek");
    }
}
