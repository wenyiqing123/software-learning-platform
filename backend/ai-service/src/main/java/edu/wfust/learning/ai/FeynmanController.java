package edu.wfust.learning.ai;

import edu.wfust.learning.common.ErrorCodes;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/ai/feynman")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class FeynmanController {
    private static final java.util.regex.Pattern SESSION_ID_PATTERN =
            java.util.regex.Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final FeynmanEvaluationService service;

    public FeynmanController(FeynmanEvaluationService service) {
        this.service = service;
    }

    @PostMapping("/evaluate")
    public FeynmanEvaluateResponse evaluate(
            @Valid @RequestBody FeynmanEvaluateRequest request,
            Authentication authentication
    ) {
        return service.evaluate(request, resolveUserId(authentication));
    }

    @PostMapping("/tutee/challenge")
    public FeynmanTuteeModels.TuteeChallengeResponse createTuteeChallenge(
            @Valid @RequestBody FeynmanTuteeModels.TuteeChallengeRequest request,
            Authentication authentication
    ) {
        return service.createTuteeChallenge(request, resolveUserId(authentication));
    }

    @PostMapping("/tutee/verify")
    public FeynmanTuteeModels.TuteeVerifyResponse verifyTuteeCritique(
            @Valid @RequestBody FeynmanTuteeModels.TuteeVerifyRequest request,
            Authentication authentication
    ) {
        return service.verifyTuteeCritique(request, resolveUserId(authentication));
    }

    @PostMapping("/tutee/quiz")
    public FeynmanTuteeModels.TuteeQuizResponse runTuteeQuiz(
            @Valid @RequestBody FeynmanTuteeModels.TuteeQuizRequest request,
            Authentication authentication
    ) {
        return service.runTuteeQuiz(request, resolveUserId(authentication));
    }

    @DeleteMapping("/sessions/{sessionId}")
    public Map<String, Object> resetSession(
            @PathVariable
            @NotBlank(message = "sessionId 不能为空")
            @Size(max = 64, message = "sessionId 长度不能超过 64 个字符")
            @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "sessionId 格式不合法")
            String sessionId,
            Authentication authentication
    ) {
        String trimmed = sessionId == null ? "" : sessionId.trim();
        if (!SESSION_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "sessionId 格式不合法。", true);
        }
        service.resetSession(trimmed, resolveUserId(authentication));
        return Map.of("sessionId", trimmed, "reset", true);
    }

    private static String resolveUserId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "__anon__";
        }
        return authentication.getName().trim();
    }
}
