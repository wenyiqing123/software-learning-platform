package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api/ai")
@Validated
public class AiController {
    private static final int MAX_CONCURRENT_STREAMS_PER_USER = 2;

    private final AnswerService answerService;
    private final PythonKnowledgeClient knowledgeClient;
    private final ExecutorService workers;
    private final ScheduledExecutorService deadlines;
    private final Duration streamTimeout;
    private final ConcurrentHashMap<String, Integer> activeStreams = new ConcurrentHashMap<>();

    public AiController(AnswerService answerService, PythonKnowledgeClient knowledgeClient,
                        @Qualifier("aiStreamWorkers") ExecutorService workers,
                        @Qualifier("aiStreamDeadlines") ScheduledExecutorService deadlines,
                        @Value("${ai.stream.timeout:120s}") Duration streamTimeout) {
        if (streamTimeout.toMillis() < 1 || streamTimeout.compareTo(Duration.ofMinutes(10)) > 0)
            throw new IllegalArgumentException("AI stream timeout must be between 1ms and 10 minutes");
        this.answerService = answerService;
        this.knowledgeClient = knowledgeClient;
        this.workers = workers;
        this.deadlines = deadlines;
        this.streamTimeout = streamTimeout;
    }

    @PreAuthorize("hasRole('STUDENT')")
    @PostMapping("/ask")
    public AnswerResponse ask(@Valid @RequestBody AnswerRequest request,
                              Authentication authentication,
                              @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (answerService.isAgentScopeEnabled()) {
            return answerService.answer(request, resolveStreamUserKey(authentication), authorization);
        }
        return answerService.answer(request);
    }

    @PreAuthorize("hasRole('ADMIN') or hasAuthority('INTERNAL_EXPERIMENT_CALL')")
    @PostMapping("/compare")
    public List<AnswerResponse> compare(@Valid @RequestBody CompareRequest request) {
        return answerService.compare(request.question(), Boolean.TRUE.equals(request.includeAblations()));
    }

    @PreAuthorize("hasRole('ADMIN') or hasAuthority('INTERNAL_EXPERIMENT_CALL')")
    @PostMapping("/compare/qwen-matrix")
    public List<AnswerResponse> compareQwenMatrix(@Valid @RequestBody CompareMatrixRequest request) {
        return answerService.compareQwenMatrix(request.question());
    }

    @PreAuthorize("hasRole('STUDENT')")
    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody AnswerRequest request, Authentication authentication,
                             @RequestHeader(value = "Authorization", required = false) String authorization,
                             HttpServletResponse response) {
        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
        }
        answerService.requireInteractive(request);
        String userKey = resolveStreamUserKey(authentication);
        Runnable releaseSlot = acquireStreamSlot(userKey);
        SseEmitter emitter = new SseEmitter(streamTimeout.toMillis() + 5_000L);
        try {
            new AnswerStreamSession(answerService, request, emitter, workers, deadlines, streamTimeout,
                    releaseSlot, userKey, authorization).start();
        } catch (Throwable error) {
            releaseSlot.run();
            throw error;
        }
        return emitter;
    }

    private static String resolveStreamUserKey(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            return "anonymous";
        }
        return authentication.getName();
    }

    /** 限制单用户并发流式问答槽位上限，防止慢请求堆积耗尽工作线程池。 */
    private Runnable acquireStreamSlot(String userKey) {
        AtomicBoolean rejected = new AtomicBoolean(false);
        activeStreams.compute(userKey, (key, current) -> {
            int count = current == null ? 0 : current;
            if (count >= MAX_CONCURRENT_STREAMS_PER_USER) {
                rejected.set(true);
                return current;
            }
            return count + 1;
        });
        if (rejected.get()) {
            throw new AiFailure(HttpStatus.TOO_MANY_REQUESTS, "STREAM_CONCURRENCY_LIMIT",
                    "当前并发提问过多，请等待上一条回答完成。", true);
        }
        AtomicBoolean released = new AtomicBoolean(false);
        return () -> {
            if (!released.compareAndSet(false, true)) {
                return;
            }
            activeStreams.computeIfPresent(userKey, (key, current) -> current <= 1 ? null : current - 1);
        };
    }

    @GetMapping("/dependencies")
    public Map<String, Object> dependencies() {
        ModelSettings settings = answerService.settings();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("configured", settings.configured());
        result.put("model", settings.model());
        result.put("temperature", settings.temperature());
        result.put("maxTokens", settings.maxTokens());
        result.put("topK", 20);
        result.put("agentScopeEnabled", answerService.isAgentScopeEnabled());
        result.put("configurationError", settings.configurationError());
        result.putAll(answerService.rankedModelInfo());
        Boolean pythonAvailable = settings.configured() ? knowledgeClient.isAvailable() : null;
        result.put("pythonKnowledgeService", pythonAvailable);
        result.put("pythonKnowledgeStatus", pythonAvailable == null ? "NOT_CHECKED" : pythonAvailable ? "UP" : "DOWN");
        return result;
    }

    /** Local startup probe; never includes model URLs, keys, or user data. */
    @GetMapping("/matrix-health")
    public Map<String, Object> matrixHealth() {
        Map<String, Object> result = new LinkedHashMap<>();
        Map<String, Object> info = answerService.rankedModelInfo();
        boolean enabled = Boolean.TRUE.equals(info.get("qwenMatrixEnabled"));
        boolean configured = Boolean.TRUE.equals(info.get("qwenMatrixConfigured"));
        result.put("status", enabled && configured ? "UP" : "DOWN");
        result.put("qwenMatrixEnabled", enabled);
        result.put("qwenMatrixConfigured", configured);
        result.put("qwenMatrixBaseModel", info.get("qwenMatrixBaseModel"));
        result.put("qwenMatrixAdapterModel", info.get("qwenMatrixAdapterModel"));
        return result;
    }

    public record CompareRequest(@NotBlank @Size(max = 2000) String question, Boolean includeAblations) { }
    public record CompareMatrixRequest(@NotBlank @Size(max = 2000) String question) { }
}
