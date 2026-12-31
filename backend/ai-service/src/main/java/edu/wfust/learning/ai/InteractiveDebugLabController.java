package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.BreakpointInspectResult;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.DebugCaseSummary;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.DebugVerifyResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/ai/debug-lab")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class InteractiveDebugLabController {
    private final InteractiveDebugLabService service;

    public InteractiveDebugLabController(InteractiveDebugLabService service) {
        this.service = service;
    }

    @GetMapping("/cases")
    public List<DebugCaseSummary> listCases() {
        return service.listCases();
    }

    @PostMapping("/inspect")
    public BreakpointInspectResult inspect(@Valid @RequestBody InspectRequest request) {
        try {
            return service.inspect(request.caseId(), request.lines());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    @PostMapping("/verify")
    public DebugVerifyResult verify(@Valid @RequestBody VerifyRequest request, Authentication auth) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        try {
            return service.verify(userId, request.caseId(), request.suspectedLine(), request.fixOptionId(), request.inspectedLines());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage());
        }
    }

    public record InspectRequest(
            @NotBlank @Size(max = 32) String caseId,
            @Size(max = 6) List<Integer> lines
    ) { }

    public record VerifyRequest(
            @NotBlank @Size(max = 32) String caseId,
            @Min(1) int suspectedLine,
            @NotBlank @Size(max = 32) String fixOptionId,
            @Size(max = 6) List<Integer> inspectedLines
    ) { }
}
