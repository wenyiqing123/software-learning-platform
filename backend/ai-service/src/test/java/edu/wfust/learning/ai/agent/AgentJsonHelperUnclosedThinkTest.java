package edu.wfust.learning.ai.agent;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AgentJsonHelperUnclosedThinkTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void stripsClosedAndUnclosedThinkBlocksWhenRecoveringJson() {
        JsonNode closed = AgentJsonHelper.parseModelJson(mapper, "<think>分析</think>{\"ok\":true}");
        assertThat(closed).isNotNull();
        assertThat(closed.path("ok").asBoolean()).isTrue();

        JsonNode unclosedTail = AgentJsonHelper.parseModelJson(
                mapper, "<think>模型思考过长未闭合 {\"draftReply\":\"安全回退前提取的合法JSON\",\"ok\":true}");
        assertThat(unclosedTail).isNotNull();
        assertThat(unclosedTail.path("ok").asBoolean()).isTrue();

        JsonNode prefixBeforeThink = AgentJsonHelper.parseModelJson(
                mapper, "{\"ok\":true}<think>后续截断");
        assertThat(prefixBeforeThink).isNotNull();
        assertThat(prefixBeforeThink.path("ok").asBoolean()).isTrue();
    }
}
