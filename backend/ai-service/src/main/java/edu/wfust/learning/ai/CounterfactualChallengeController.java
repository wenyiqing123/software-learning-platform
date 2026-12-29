package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Challenge;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Edge;
import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Verification;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 助教反事实边界追问端点（已受 /api/ai/tutor/** STUDENT 角色规则保护）。
 */
@RestController
@RequestMapping("/api/ai/tutor/counterfactual")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class CounterfactualChallengeController {

    public record GenerateRequest(@NotEmpty @Size(max = 12) List<Edge> triples) { }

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

    private record StoredChallenge(String ownerUserId, Challenge challenge) { }

    private final Map<String, StoredChallenge> store = new ConcurrentHashMap<>();

    @PostMapping("/generate")
    public GenerateResponse generate(@Valid @RequestBody GenerateRequest request, Authentication auth) {
        Challenge challenge = CounterfactualChallengeBuilder.build(request.triples());
        String id = "cf_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        if (store.size() > 512) {
            store.clear();
        }
        store.put(id, new StoredChallenge(userId(auth), challenge));
        return new GenerateResponse(
                id,
                challenge.anchorSubject(),
                challenge.anchorPredicate(),
                challenge.anchorObject(),
                challenge.scenarioPrompt(),
                challenge.guidingHint()
        );
    }

    @PostMapping("/verify")
    public VerifyResponse verify(@Valid @RequestBody VerifyRequest request, Authentication auth) {
        StoredChallenge stored = store.get(request.challengeId());
        if (stored == null || !userId(auth).equals(stored.ownerUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "反事实挑战不存在或无权访问");
        }
        Verification v = CounterfactualChallengeBuilder.verify(stored.challenge(), request.studentReasoning());
        return new VerifyResponse(request.challengeId(), v.passed(), v.score(), v.feedback(), v.expectedMechanism());
    }

    private static String userId(Authentication auth) {
        return auth == null || auth.getName() == null ? "__anon__" : auth.getName().trim();
    }
}
