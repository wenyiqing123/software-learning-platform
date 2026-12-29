package edu.wfust.learning.ai;

import edu.wfust.learning.ai.TeacherQaCopilotModels.TeacherQaDraftRequest;
import edu.wfust.learning.ai.TeacherQaCopilotModels.TeacherQaDraftResponse;
import edu.wfust.learning.ai.TeacherQaGraphModels.TeacherQaExtractRequest;
import edu.wfust.learning.ai.TeacherQaGraphModels.TeacherQaExtractResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端教师答疑知识图谱（Space 3）候选三元组抽取与人机协同草稿副驾驶控制器（方案 A1 + Tutor CoPilot）。
 */
@RestController
@RequestMapping("/api/ai/admin/teacher-qa-graph")
@Validated
@PreAuthorize("hasRole('ADMIN')")
public class TeacherQaGraphController {

    private final TeacherQaTripleExtractionService extractionService;
    private final TeacherQaDraftCopilotService copilotService;

    public TeacherQaGraphController(TeacherQaTripleExtractionService extractionService) {
        this(extractionService, null);
    }

    @Autowired
    public TeacherQaGraphController(
            TeacherQaTripleExtractionService extractionService,
            TeacherQaDraftCopilotService copilotService
    ) {
        this.extractionService = extractionService;
        this.copilotService = copilotService;
    }

    @PostMapping("/extract")
    public TeacherQaExtractResponse extract(@Valid @RequestBody TeacherQaExtractRequest request) {
        return extractionService.extract(request);
    }

    @PostMapping("/draft-reply")
    public TeacherQaDraftResponse draftReply(@Valid @RequestBody TeacherQaDraftRequest request) {
        if (copilotService == null) {
            throw new IllegalStateException("TeacherQaDraftCopilotService 未初始化");
        }
        return copilotService.draftReply(request);
    }
}
