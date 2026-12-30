package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateRequest;
import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateResponse;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicCasePublicView;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/ai/code-clinic")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class CodeReviewClinicController {

    private final CodeReviewClinicService service;

    public CodeReviewClinicController(CodeReviewClinicService service) {
        this.service = service;
    }

    @GetMapping("/cases")
    public List<ClinicCasePublicView> cases() {
        return service.listCases();
    }

    @PostMapping("/evaluate")
    public ClinicEvaluateResponse evaluate(
            @Valid @RequestBody ClinicEvaluateRequest request,
            org.springframework.security.core.Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.evaluate(request, userId);
    }
}
