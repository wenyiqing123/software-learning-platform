package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CaseRubricModels.CasePromptResponse;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseRequest;
import edu.wfust.learning.ai.CaseRubricModels.EvaluateCaseResponse;
import edu.wfust.learning.ai.CaseRubricModels.GenerateCaseRequest;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生端软件工程开放案例 KG-Rubric 透明采分控制器。
 */
@RestController
@RequestMapping("/api/ai/case-rubric")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class CaseRubricController {

    private final CaseRubricService service;

    public CaseRubricController(CaseRubricService service) {
        this.service = service;
    }

    @PostMapping("/generate")
    public CasePromptResponse generate(@Valid @RequestBody GenerateCaseRequest request, Authentication authentication) {
        return service.generateCase(userId(authentication), request.topic());
    }

    @PostMapping("/evaluate")
    public EvaluateCaseResponse evaluate(@Valid @RequestBody EvaluateCaseRequest request, Authentication authentication) {
        return service.evaluate(userId(authentication), request);
    }

    private static String userId(Authentication authentication) {
        return authentication == null || authentication.getName() == null ? "__anon__" : authentication.getName().trim();
    }
}
