package edu.wfust.learning.platform.tutor;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/unresolved-questions")
@PreAuthorize("hasRole('ADMIN')")
public class AdminUnresolvedQuestionController {
    private final TutorUnresolvedQuestionService service;

    public AdminUnresolvedQuestionController(TutorUnresolvedQuestionService service) {
        this.service = service;
    }

    @GetMapping
    public TutorUnresolvedQuestionService.AdminQuestionListResponse list(
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String keyword) {
        return service.adminList(status, keyword);
    }

    @PostMapping("/{id}/reply")
    public TutorUnresolvedQuestionService.AdminQuestionView reply(
            Authentication auth,
            @PathVariable long id,
            @Valid @RequestBody TutorUnresolvedQuestionService.ReplyRequest body) {
        return service.adminReply(Long.parseLong(auth.getName()), id, body);
    }

    @PostMapping("/{id}/graph-upsert")
    public TutorUnresolvedQuestionService.TeacherQaGraphUpsertResponse graphUpsert(
            @PathVariable long id,
            @Valid @RequestBody TutorUnresolvedQuestionService.GraphUpsertRequest body) {
        return service.adminUpsertToGraph(id, body);
    }
}
