package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalFilesFallbackPreparationTest {

    @Test
    void toollessFallbackPreservesKnowledgeRetrievalAndLocalFilesNoncePrompt() {
        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.spaceId()).thenReturn(3);
        PythonKnowledgeResponse kbResp = new PythonKnowledgeResponse(
                "黑盒测试",
                List.of(new PythonEntity("黑盒测试", "黑盒测试", "dict", 0.95)),
                List.of(new PythonTriple("黑盒测试", "包含", "等价类划分", 0.92)),
                "基于知识图谱三元组 [1] 黑盒测试 — 包含 — 等价类划分 回答。",
                true,
                "tpl"
        );
        when(knowledgeClient.retrieve(anyString(), anyList(), anyList())).thenReturn(kbResp);
        when(knowledgeClient.retrieve(anyString(), anyList(), anyList(), anyList())).thenReturn(kbResp);

        ModelSettings settings = new ModelSettings(
                "https://api.example.com/v1", "sk-test-123", "gpt-test", 0.2, 2048, Duration.ofSeconds(30));
        AiModelClient defaultModel = mock(AiModelClient.class);
        when(defaultModel.settings()).thenReturn(settings);

        AnswerPreparationCoordinator coordinator = new AnswerPreparationCoordinator(
                knowledgeClient, new PromptStrategy(new ObjectMapper()), defaultModel, defaultModel, null
        );

        AnswerRequest fallbackReq = new AnswerRequest(
                "", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "sess-fb", false, null,
                List.of(new AnswerRequest.LocalFileContextInput("notes.md", ".md", "FALLBACK_LOCAL_CONTENT", null))
        );
        AnswerSnapshot snapshot = coordinator.retrieveSnapshot(fallbackReq, false);
        assertThat(snapshot.knowledge()).isNotNull();
        assertThat(snapshot.knowledge().hasEvidence()).isTrue();

        AnswerService.PreparedAnswer prepared = coordinator.prepare(fallbackReq, snapshot, null);
        assertThat(prepared.prompt()).contains("FALLBACK_LOCAL_CONTENT");
        assertThat(prepared.prompt()).contains("source=\"local_workspace\"");
        assertThat(prepared.prompt()).contains("nonce=\"");
    }
}
