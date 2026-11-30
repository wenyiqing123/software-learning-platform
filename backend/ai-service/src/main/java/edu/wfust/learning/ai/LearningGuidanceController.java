package edu.wfust.learning.ai;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个性化学习路径可解释自然语言导学建议接口（限 STUDENT 调用）。
 */
@RestController
@RequestMapping("/api/ai")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class LearningGuidanceController {
    private final LearningGuidanceService service;

    public LearningGuidanceController(LearningGuidanceService service) {
        this.service = service;
    }

    @PostMapping("/learning-guidance")
    public LearningGuidanceResponse generate(@Valid @RequestBody LearningGuidanceRequest request) {
        return service.generate(request);
    }
}
