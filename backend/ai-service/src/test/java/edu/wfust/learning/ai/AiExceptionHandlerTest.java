package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import static org.hamcrest.Matchers.matchesPattern;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiExceptionHandlerTest {
    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService deadlines = Executors.newSingleThreadScheduledExecutor();
    private AnswerService answerService;
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        answerService = mock(AnswerService.class);
        var controller = new AiController(answerService, mock(PythonKnowledgeClient.class), workers, deadlines, Duration.ofSeconds(2));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .addFilters(new TraceIdFilter())
                .setControllerAdvice(new AiExceptionHandler())
                .build();
    }

    @AfterEach
    void teardown() {
        workers.shutdownNow();
        deadlines.shutdownNow();
    }

    @Test
    void attachesTraceIdOnInvalidPayloadAndMethodNotAllowed() throws Exception {
        mvc.perform(post("/api/ai/ask")
                        .header(TraceHeaders.REQUEST_ID, "trace-ai-400")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, "trace-ai-400"))
                .andExpect(jsonPath("$.code").value(ErrorCodes.INVALID_AI_REQUEST))
                .andExpect(jsonPath("$.traceId").value("trace-ai-400"));

        mvc.perform(get("/api/ai/ask"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, matchesPattern("^[a-f0-9]{32}$")))
                .andExpect(jsonPath("$.code").value(ErrorCodes.METHOD_NOT_ALLOWED))
                .andExpect(jsonPath("$.traceId").value(matchesPattern("^[a-f0-9]{32}$")));
    }

    @Test
    void returnsUniformErrorWithTraceIdOnUnexpectedException() throws Exception {
        when(answerService.answer(any())).thenThrow(new RuntimeException("unexpected boom"));

        mvc.perform(post("/api/ai/ask")
                        .header(TraceHeaders.REQUEST_ID, "trace-ai-500")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"什么是需求分析\",\"mode\":\"DIRECT\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string(TraceHeaders.REQUEST_ID, "trace-ai-500"))
                .andExpect(jsonPath("$.code").value(ErrorCodes.AI_INTERNAL_ERROR))
                .andExpect(jsonPath("$.traceId").value("trace-ai-500"));
    }
}
