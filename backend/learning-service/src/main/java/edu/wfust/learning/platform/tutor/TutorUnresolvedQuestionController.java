package edu.wfust.learning.platform.tutor;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/tutor/unresolved-questions")
@PreAuthorize("hasRole('STUDENT')")
public class TutorUnresolvedQuestionController {
    private final TutorUnresolvedQuestionService service;
    private final UnresolvedQuestionNotificationBroker broker;

    public TutorUnresolvedQuestionController(TutorUnresolvedQuestionService service,
                                             UnresolvedQuestionNotificationBroker broker) {
        this.service = service;
        this.broker = broker;
    }

    @PostMapping
    public ResponseEntity<TutorUnresolvedQuestionService.StudentQuestionView> submit(
            Authentication auth,
            @Valid @RequestBody TutorUnresolvedQuestionService.CreateRequest body) {
        var created = service.submit(studentId(auth), body);
        return ResponseEntity.status(created.duplicate() ? HttpStatus.OK : HttpStatus.CREATED).body(created);
    }

    @PostMapping("/triage")
    public ResponseEntity<TutorUnresolvedQuestionService.TriageResponse> triage(
            Authentication auth,
            @Valid @RequestBody TutorUnresolvedQuestionService.CreateRequest body) {
        var result = service.triageZeroEvidence(studentId(auth), body);
        HttpStatus status = "ESCALATED".equals(result.outcome()) && result.ticket() != null && !result.ticket().duplicate()
                ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result);
    }

    @GetMapping("/mine")
    public List<TutorUnresolvedQuestionService.StudentQuestionView> mine(
            Authentication auth,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(required = false) String keyword) {
        return service.listMine(studentId(auth), status, keyword);
    }

    @GetMapping("/unread-count")
    public TutorUnresolvedQuestionService.UnreadCountResponse unreadCount(Authentication auth) {
        return new TutorUnresolvedQuestionService.UnreadCountResponse(service.unreadCount(studentId(auth)));
    }

    @PatchMapping("/{id}/read")
    public TutorUnresolvedQuestionService.StudentQuestionView markRead(
            Authentication auth,
            @PathVariable long id) {
        return service.markRead(studentId(auth), id);
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication auth, HttpServletResponse response) {
        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
        }
        long sid = studentId(auth);
        return broker.subscribe(sid, service.unreadCount(sid));
    }

    @PostMapping("/{id}/to-note")
    public TutorUnresolvedQuestionService.TeacherQaNoteSeedResponse toNote(
            Authentication auth,
            @PathVariable long id) {
        return service.toNote(studentId(auth), id);
    }

    @PostMapping("/{id}/to-flashcard")
    public TutorUnresolvedQuestionService.TeacherQaFlashcardSeedResponse toFlashcard(
            Authentication auth,
            @PathVariable long id) {
        return service.toFlashcard(studentId(auth), id);
    }

    private long studentId(Authentication auth) {
        return Long.parseLong(auth.getName());
    }
}
