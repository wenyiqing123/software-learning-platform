package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseRequest;
import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作区 .mmd 建模语义诊断端点（已受 /api/ai/workspace/** STUDENT 角色规则保护）。
 */
@RestController
@RequestMapping("/api/ai/workspace")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class WorkspaceModelingDiagnosticController {

    private final WorkspaceModelingDiagnosticService service;

    public WorkspaceModelingDiagnosticController(WorkspaceModelingDiagnosticService service) {
        this.service = service;
    }

    @PostMapping("/mmd-diagnose")
    public MmdDiagnoseResponse diagnose(
            @Valid @RequestBody MmdDiagnoseRequest request,
            org.springframework.security.core.Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.diagnose(request, userId);
    }
}
