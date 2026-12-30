package edu.wfust.learning.ai;

import edu.wfust.learning.ai.SrsAmbiguityClinicModels.SrsEvaluateRequest;
import edu.wfust.learning.ai.SrsAmbiguityClinicModels.SrsEvaluateResponse;
import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator.SrsCasePublicView;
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
@RequestMapping("/api/ai/srs-clinic")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class SrsAmbiguityClinicController {

    private final SrsAmbiguityClinicService service;

    public SrsAmbiguityClinicController(SrsAmbiguityClinicService service) {
        this.service = service;
    }

    @GetMapping("/cases")
    public List<SrsCasePublicView> cases() {
        return service.listCases();
    }

    @PostMapping("/evaluate")
    public SrsEvaluateResponse evaluate(
            @Valid @RequestBody SrsEvaluateRequest request,
            Authentication auth
    ) {
        String userId = auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
        return service.evaluate(request, userId);
    }
}
