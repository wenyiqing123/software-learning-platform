package edu.wfust.learning.ai;

import edu.wfust.learning.ai.ConceptMapAssessmentModels.ConceptMapChallengeResponse;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapRequest;
import edu.wfust.learning.ai.ConceptMapAssessmentModels.EvaluateConceptMapResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生自建概念图与标准图谱双对齐评估控制器。
 */
@RestController
@RequestMapping("/api/ai/concept-map")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class ConceptMapAssessmentController {

    private final ConceptMapAssessmentService service;

    public ConceptMapAssessmentController(ConceptMapAssessmentService service) {
        this.service = service;
    }

    @GetMapping("/challenge")
    public ConceptMapChallengeResponse challenge(
            @RequestParam("topic") @NotBlank @Size(max = 120) String topic,
            @RequestParam(name = "maxNodes", defaultValue = "6") @Min(4) @Max(8) int maxNodes,
            Authentication authentication
    ) {
        return service.createChallenge(userId(authentication), topic, maxNodes);
    }

    @PostMapping("/evaluate")
    public EvaluateConceptMapResponse evaluate(
            @Valid @RequestBody EvaluateConceptMapRequest request,
            Authentication authentication
    ) {
        return service.evaluate(userId(authentication), request);
    }

    private static String userId(Authentication authentication) {
        return authentication == null || authentication.getName() == null ? "__anon__" : authentication.getName().trim();
    }
}
