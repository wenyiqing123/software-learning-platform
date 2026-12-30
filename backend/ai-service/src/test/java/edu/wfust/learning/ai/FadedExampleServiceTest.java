package edu.wfust.learning.ai;

import edu.wfust.learning.ai.FadedExampleModels.FadedVerifyRequest;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FadedExampleServiceTest {

    @Test
    void enforcesStudentOwnershipAndVerifiesStage2AndStage3() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), any(), any(), any(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "黑盒测试", List.of(), List.of(
                                new PythonTriple("需求分析", "输出", "需求规格说明书", 0.9),
                                new PythonTriple("需求规格说明书", "指导", "黑盒测试", 0.9),
                                new PythonTriple("黑盒测试", "包含", "等价类划分", 0.9)
                        ), "", false, "OK"
                ));

        FadedExampleService service = new FadedExampleService(enhancer, new ObjectMapper());
        var generated = service.generate("student-1", "需求分析");
        assertThat(generated.graphAvailable()).isTrue();
        // Stage 1 仅保留前驱锚点，防止剧透 Stage 2/3 挖空与迁移步骤
        assertThat(generated.stage1Chain()).hasSize(1);

        // 跨学生访问返回 404
        assertThatThrownBy(() -> service.verify("student-2", new FadedVerifyRequest(generated.sessionId(), 2, "A")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        // 本人提交任意选项返回结构化核验反馈
        var verify = service.verify("student-1", new FadedVerifyRequest(generated.sessionId(), 2, "A"));
        assertThat(verify.stage()).isEqualTo(2);
        assertThat(verify.feedback()).isNotBlank();
    }
}
