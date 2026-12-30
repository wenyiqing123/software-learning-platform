package edu.wfust.learning.ai;

import edu.wfust.learning.ai.BlackBoxTestLabModels.BlackBoxEvaluateRequest;
import edu.wfust.learning.ai.BlackBoxTestLabModels.BlackBoxEvaluateResponse;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.BlackBoxCasePublicView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/ai/blackbox-lab")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class BlackBoxTestLabController {

    private final BlackBoxTestLabService service;

    public BlackBoxTestLabController(BlackBoxTestLabService service) {
        this.service = service;
    }

    @GetMapping("/cases")
    public List<BlackBoxCasePublicView> cases() {
        return service.listCases();
    }

    @PostMapping("/evaluate")
    public BlackBoxEvaluateResponse evaluate(
            @Valid @RequestBody BlackBoxEvaluateRequest request,
            Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.evaluate(request, userId);
    }
}
