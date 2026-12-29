package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.ModelingDiagnosticResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class WorkspaceModelingDiagnosticModels {
    private WorkspaceModelingDiagnosticModels() { }

    public record MmdDiagnoseRequest(
            @NotBlank(message = "请提供 Mermaid 建模源码")
            @Size(max = 12000, message = "建模源码长度不能超过 12000 字符")
            String mermaidCode,
            @Size(max = 120) String topic,
            @Size(max = 120) String filename
    ) { }

    public record MmdDiagnoseResponse(
            String topic,
            boolean graphAvailable,
            int evidenceCount,
            List<String> evidenceTriples,
            ModelingDiagnosticResult diagnostic
    ) { }
}
