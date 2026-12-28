package edu.wfust.learning.ai;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;

@RestController
@RequestMapping("/api/ai/tutor")
@org.springframework.security.access.prepost.PreAuthorize("hasRole('STUDENT')")
public class TutorHintController {
    private final TutorHintService service;
    private final ExecutorService workers;
    private final ScheduledExecutorService deadlines;
    private final Duration streamTimeout;

    public TutorHintController(TutorHintService service) {
        this(service, null, null, Duration.ofSeconds(120));
    }

    @Autowired
    public TutorHintController(
            TutorHintService service,
            @Qualifier("aiStreamWorkers") ExecutorService workers,
            @Qualifier("aiStreamDeadlines") ScheduledExecutorService deadlines,
            @Value("${ai.stream.timeout:120s}") Duration streamTimeout
    ) {
        if (streamTimeout.toMillis() < 1 || streamTimeout.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("AI stream timeout must be between 1ms and 10 minutes");
        }
        this.service = service;
        this.workers = workers;
        this.deadlines = deadlines;
        this.streamTimeout = streamTimeout;
    }

    @PostMapping("/hint")
    public TutorHintResponse hint(@Valid @RequestBody TutorHintRequest request) {
        return service.hint(request);
    }

    @PostMapping(value = "/hint/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamHint(@Valid @RequestBody TutorHintRequest request, HttpServletResponse response) {
        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
        }
        if (workers == null || deadlines == null) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "AI_BUSY", "流式提示执行器暂未就绪。", true);
        }
        SseEmitter emitter = new SseEmitter(streamTimeout.toMillis() + 5_000L);
        new TutorHintStreamSession(service, request, emitter, workers, deadlines, streamTimeout).start();
        return emitter;
    }
}
