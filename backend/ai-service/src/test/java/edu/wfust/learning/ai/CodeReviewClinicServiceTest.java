package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateRequest;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodeReviewClinicServiceTest {

    @Test
    void returnsCasesAndEvaluatesWithGraphEvidence() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), any(), any(), any(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "开闭原则", List.of(), List.of(new PythonTriple("开闭原则", "核心要求", "对扩展开放对修改关闭", 0.95)),
                        "", false, "OK"
                ));

        CodeReviewClinicService service = new CodeReviewClinicService(enhancer);
        assertThat(service.listCases()).hasSize(6);

        var resp = service.evaluate(new ClinicEvaluateRequest(
                "ocp-discount-switch", List.of(3, 4, 5), "开闭原则 (OCP)", "抽象策略接口利用多态扩展"
        ));
        assertThat(resp.graphAvailable()).isTrue();
        assertThat(resp.evidenceTriples()).anyMatch(t -> t.contains("开闭原则"));
        assertThat(resp.evaluation().score()).isEqualTo(100);
    }

    @Test
    void rejectsUnknownCaseWith404() {
        CodeReviewClinicService service = new CodeReviewClinicService(null);
        assertThatThrownBy(() -> service.evaluate(new ClinicEvaluateRequest("missing-id", List.of(1), "SRP", "")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");
    }
}
