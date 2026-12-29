package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseRequest;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkspaceModelingDiagnosticServiceTest {

    @Test
    void combinesGraphTriplesToCatchReversedEdges() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonKnowledgeResponse mockResp = new PythonKnowledgeResponse(
                "需求分析", List.of(), List.of(new PythonTriple("需求分析", "先修", "软件设计", 0.95)),
                "", false, "OK"
        );
        when(enhancer.retrieve(anyString(), any(), any(), any(), anyBoolean())).thenReturn(mockResp);

        WorkspaceModelingDiagnosticService service = new WorkspaceModelingDiagnosticService(enhancer);
        var resp = service.diagnose(new MmdDiagnoseRequest("flowchart TD\nA[软件设计] --> B[需求分析]", "需求分析", "arch.mmd"));

        assertThat(resp.graphAvailable()).isTrue();
        assertThat(resp.evidenceCount()).isEqualTo(1);
        assertThat(resp.diagnostic().issues()).anyMatch(i -> i.code().equals("RELATION_DIRECTION_REVERSED"));
    }

    @Test
    void degradesGracefullyWhenBridgeOffline() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), any(), any(), any(), anyBoolean()))
                .thenThrow(new RuntimeException("Bridge offline"));

        WorkspaceModelingDiagnosticService service = new WorkspaceModelingDiagnosticService(enhancer);
        var resp = service.diagnose(new MmdDiagnoseRequest("flowchart TD\nDAO[数据访问层] --> UI[表现层]", "分层架构", "layer.mmd"));

        assertThat(resp.graphAvailable()).isFalse();
        assertThat(resp.evidenceCount()).isZero();
        assertThat(resp.diagnostic().issues()).anyMatch(i -> i.code().equals("LAYER_REVERSE_DEPENDENCY"));
    }
}
