package edu.wfust.learning.platform.quiz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 错题闭环控制器：AI 归因剖析、相似题推荐、验证式消错作答、闪卡/笔记沉淀。
 */
@RestController
@RequestMapping("/api/quiz/wrong-questions")
@PreAuthorize("hasRole('STUDENT')")
public class WrongQuestionClosedLoopController {
    private final WrongQuestionClosedLoopService service;

    public WrongQuestionClosedLoopController(WrongQuestionClosedLoopService service) {
        this.service = service;
    }

    @PostMapping("/{questionId}/analyze")
    public WrongQuestionClosedLoopService.WrongAnalysisView analyze(
            Authentication authentication,
            @PathVariable Long questionId,
            @RequestParam(required = false, defaultValue = "false") boolean forceRefresh,
            @RequestHeader(value = "Authorization", required = false) String authorization
    ) {
        return service.analyze(Long.parseLong(authentication.getName()), questionId, forceRefresh, authorization);
    }

    @GetMapping("/{questionId}/remediation-context")
    public WrongQuestionClosedLoopService.RemediationContextView remediationContext(
            Authentication authentication,
            @PathVariable Long questionId
    ) {
        return service.remediationContext(Long.parseLong(authentication.getName()), questionId);
    }

    @GetMapping("/{questionId}/similar-questions")
    public List<WrongQuestionClosedLoopService.SimilarQuestionView> similarQuestions(
            Authentication authentication,
            @PathVariable Long questionId,
            @RequestParam(required = false, defaultValue = "4") int limit
    ) {
        return service.similarQuestions(Long.parseLong(authentication.getName()), questionId, limit);
    }

    @PostMapping("/{sourceQuestionId}/verify-attempt")
    public WrongQuestionClosedLoopService.VerifyAttemptResponse verifyAttempt(
            Authentication authentication,
            @PathVariable Long sourceQuestionId,
            @Valid @RequestBody VerifyAttemptRequest request
    ) {
        return service.verifyAttempt(
                Long.parseLong(authentication.getName()),
                sourceQuestionId,
                request.attemptQuestionId(),
                request.answer()
        );
    }

    @PostMapping("/{questionId}/to-flashcard")
    public WrongQuestionClosedLoopService.FlashcardSeedResponse toFlashcard(
            Authentication authentication,
            @PathVariable Long questionId
    ) {
        return service.toFlashcard(Long.parseLong(authentication.getName()), questionId);
    }

    @PostMapping("/{questionId}/to-note")
    public WrongQuestionClosedLoopService.NoteSeedResponse toNote(
            Authentication authentication,
            @PathVariable Long questionId
    ) {
        return service.toNote(Long.parseLong(authentication.getName()), questionId);
    }

    public record VerifyAttemptRequest(@NotNull Long attemptQuestionId, @NotEmpty List<String> answer) { }
}
