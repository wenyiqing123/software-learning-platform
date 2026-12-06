package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeRequest;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 错题 AI + 知识图谱三元组联合归因接口（限 STUDENT 调用）。
 */
@RestController
@RequestMapping("/api/ai/wrong-question")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class WrongQuestionAnalyzeController {
    private final WrongQuestionAnalyzeService service;

    public WrongQuestionAnalyzeController(WrongQuestionAnalyzeService service) {
        this.service = service;
    }

    @PostMapping("/analyze")
    public WrongQuestionAnalyzeResponse analyze(@Valid @RequestBody WrongQuestionAnalyzeRequest request) {
        return service.analyze(request);
    }
}
