package edu.wfust.learning.ai;

import edu.wfust.learning.ai.ArchitectureDebateModels.DebateTopicOption;
import edu.wfust.learning.ai.ArchitectureDebateModels.DebateVerdictRequest;
import edu.wfust.learning.ai.ArchitectureDebateModels.DebateVerdictResponse;
import edu.wfust.learning.ai.ArchitectureDebateModels.StartDebateRequest;
import edu.wfust.learning.ai.ArchitectureDebateModels.StartDebateResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学生端双视角工程架构微研讨沙盒控制器。
 */
@RestController
@RequestMapping("/api/ai/debate")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class ArchitectureDebateController {

    private final ArchitectureDebateService service;

    public ArchitectureDebateController(ArchitectureDebateService service) {
        this.service = service;
    }

    @GetMapping("/topics")
    public List<DebateTopicOption> topics() {
        return service.listTopics();
    }

    @PostMapping("/start")
    public StartDebateResponse start(@Valid @RequestBody StartDebateRequest request, Authentication authentication) {
        return service.startDebate(userId(authentication), request);
    }

    @PostMapping("/verdict")
    public DebateVerdictResponse verdict(@Valid @RequestBody DebateVerdictRequest request, Authentication authentication) {
        return service.submitVerdict(userId(authentication), request);
    }

    private static String userId(Authentication authentication) {
        return authentication == null || authentication.getName() == null ? "__anon__" : authentication.getName().trim();
    }
}
