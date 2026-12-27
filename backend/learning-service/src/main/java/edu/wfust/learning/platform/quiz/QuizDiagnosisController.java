package edu.wfust.learning.platform.quiz;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/quizzes")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('STUDENT')")
public class QuizDiagnosisController {
    private final QuizDiagnosisService service;
    public QuizDiagnosisController(QuizDiagnosisService service) { this.service = service; }

    @PostMapping("/{questionId}/diagnosis")
    public List<QuizDiagnosisService.DiagnosisView> diagnose(Authentication authentication,
            @PathVariable Long questionId,
            @Valid @RequestBody DiagnosisRequest request) {
        return service.diagnose(Long.parseLong(authentication.getName()), questionId, request.selected());
    }

    public record DiagnosisRequest(@NotEmpty @Size(max = 8)
        List<@NotBlank @Pattern(regexp = "[A-H]|TRUE|FALSE") String> selected) { }
}
