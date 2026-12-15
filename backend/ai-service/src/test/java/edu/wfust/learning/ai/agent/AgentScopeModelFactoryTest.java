package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.ModelSettings;
import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentScopeModelFactoryTest {

    @Test
    void doesNotFailConstructionWhenApiKeyIsBlankAndFailsLazilyOnCreate() {
        ModelSettings unconfigured = new ModelSettings(
                "https://api.deepseek.com", "", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(10));
        AgentScopeModelFactory factory = new AgentScopeModelFactory(unconfigured);

        assertThatThrownBy(() -> factory.createChatModel(false))
                .isInstanceOf(AiFailure.class)
                .hasMessageContaining("未配置");
    }

    @Test
    void configuresDeepSeekCompatibleModelWithoutNativeStructuredOutputWithTools() {
        ModelSettings deepSeekSettings = new ModelSettings(
                "https://api.deepseek.com", "sk-test-123", "deepseek-chat", 0.2, 512, Duration.ofSeconds(15));
        AgentScopeModelFactory factory = new AgentScopeModelFactory(deepSeekSettings);

        Model chatModel = factory.createChatModel(true);
        assertThat(chatModel).isInstanceOf(OpenAIChatModel.class);
        assertThat(chatModel.getModelName()).isEqualTo("deepseek-chat");
        assertThat(chatModel.supportsNativeStructuredOutputWithTools()).isFalse();
        assertThat(AgentScopeModelFactory.isDeepSeekEndpoint("https://api.deepseek.com", "deepseek-chat")).isTrue();
        assertThat(AgentScopeModelFactory.isDeepSeekEndpoint("https://api.openai.com/v1", "gpt-4o-mini")).isFalse();
    }
}
