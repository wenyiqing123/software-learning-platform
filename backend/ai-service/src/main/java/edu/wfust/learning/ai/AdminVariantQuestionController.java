package edu.wfust.learning.ai;

import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsRequest;
import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端图谱约束变式题与迷思干扰项草稿工厂控制器。
 */
@RestController
@RequestMapping("/api/ai/admin/question-bank")
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class AdminVariantQuestionController {

    private final AdminVariantQuestionService service;

    public AdminVariantQuestionController(AdminVariantQuestionService service) {
        this.service = service;
    }

    @PostMapping("/generate-drafts")
    public GenerateVariantDraftsResponse generateDrafts(@Valid @RequestBody GenerateVariantDraftsRequest request) {
        return service.generateDrafts(request);
    }
}
