package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Edge;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 助教反事实边界追问端点（已受 /api/ai/tutor/** STUDENT 角色规则保护）。
 */
@RestController
@RequestMapping("/api/ai/tutor/counterfactual")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class CounterfactualChallengeController {

    public record ValidatedEdge(
            @NotBlank @Size(max = 120) String subject,
            @NotBlank @Size(max = 80) String predicate,
            @NotBlank @Size(max = 120) String object
    ) {
        public Edge toEdge() {
            return new Edge(subject, predicate, object);
        }
    }

    public record GenerateRequest(@NotEmpty @Size(max = 12) List<@Valid ValidatedEdge> triples) { }

    public record GenerateResponse(
            String challengeId,
            String anchorSubject,
            String anchorPredicate,
            String anchorObject,
            String scenarioPrompt,
            String guidingHint
    ) { }

    public record VerifyRequest(
            @NotBlank @Size(max = 80) String challengeId,
            @NotBlank @Size(max = 1000) String studentReasoning
    ) { }

    public record VerifyResponse(
            String challengeId,
            boolean passed,
            int score,
            String feedback,
            String expectedMechanism
    ) { }

    private final CounterfactualChallengeService service;

    public CounterfactualChallengeController() {
        this(new CounterfactualChallengeService());
    }

    @Autowired
    public CounterfactualChallengeController(CounterfactualChallengeService service) {
        this.service = service;
    }

    @PostMapping("/generate")
    public GenerateResponse generate(@Valid @RequestBody GenerateRequest request, Authentication auth) {
        List<Edge> edges = request.triples().stream().map(ValidatedEdge::toEdge).toList();
        return service.generate(userId(auth), edges);
    }

    @PostMapping("/verify")
    public VerifyResponse verify(@Valid @RequestBody VerifyRequest request, Authentication auth) {
        return service.verify(userId(auth), request.challengeId(), request.studentReasoning());
    }

    private static String userId(Authentication auth) {
        return auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
    }
}
