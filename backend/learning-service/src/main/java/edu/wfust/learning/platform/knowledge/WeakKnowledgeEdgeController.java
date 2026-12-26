package edu.wfust.learning.platform.knowledge;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/knowledge/weak-edges")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class WeakKnowledgeEdgeController {

    private final WeakKnowledgeEdgeService service;

    public WeakKnowledgeEdgeController(WeakKnowledgeEdgeService service) {
        this.service = service;
    }

    @GetMapping
    public WeakKnowledgeEdgeService.WeakEdgesResponse weakEdges(
            Authentication authentication,
            @RequestParam(required = false) @Positive Long courseId,
            @RequestParam(required = false) @Size(max = 160) String entity
    ) {
        long userId = Long.parseLong(authentication.getName());
        return service.findWeakEdges(userId, courseId, entity);
    }
}
