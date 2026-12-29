package edu.wfust.learning.ai;

import edu.wfust.learning.ai.TeacherQaGraphModels.TeacherQaExtractRequest;
import edu.wfust.learning.ai.TeacherQaGraphModels.TeacherQaExtractResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端教师答疑知识图谱（Space 3）候选三元组抽取与跨图拓扑审计控制器（方案 A1）。
 */
@RestController
@RequestMapping("/api/ai/admin/teacher-qa-graph")
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class TeacherQaGraphController {

    private final TeacherQaTripleExtractionService extractionService;

    public TeacherQaGraphController(TeacherQaTripleExtractionService extractionService) {
        this.extractionService = extractionService;
    }

    @PostMapping("/extract")
    public TeacherQaExtractResponse extract(@Valid @RequestBody TeacherQaExtractRequest request) {
        return extractionService.extract(request);
    }
}
