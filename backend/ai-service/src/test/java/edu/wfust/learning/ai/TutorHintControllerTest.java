package edu.wfust.learning.ai;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TutorHintControllerTest {
    private final TutorHintService service = mock(TutorHintService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new TutorHintController(service))
            .setControllerAdvice(new AiExceptionHandler()).build();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test void returnsLayeredHintContractWithoutPromptFields() throws Exception {
        when(service.hint(any())).thenReturn(new TutorHintResponse("问题", 2, "相关证据", true,
                List.of(new TutorHintResponse.HintEvidence("数据流图", "包含", "加工", .9)), true, "GRAPH_EVIDENCE"));
        mvc.perform(post("/api/ai/tutor/hint").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"问题\",\"level\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value(2))
                .andExpect(jsonPath("$.hasEvidence").value(true))
                .andExpect(jsonPath("$.evidence[0].subject").value("数据流图"))
                .andExpect(jsonPath("$.nextLevelAvailable").value(true))
                .andExpect(jsonPath("$.prompt").doesNotExist());
    }

    @Test void forwardsExplicitEntitiesToHintService() throws Exception {
        when(service.hint(any())).thenReturn(new TutorHintResponse("问题", 1, "方向", false, List.of(), false, "NO_EVIDENCE"));
        mvc.perform(post("/api/ai/tutor/hint").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"如何命名？\",\"level\":1,\"entities\":[\"加工\"]}"))
                .andExpect(status().isOk());
        verify(service).hint(argThat(req -> req.entities().equals(List.of("加工"))));
    }

    @Test void rejectsInvalidHintLevelBeforeCallingService() throws Exception {
        mvc.perform(post("/api/ai/tutor/hint").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"问题\",\"level\":4}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void streamsLevelThreeHintDeltasAndFinalDoneEvent() throws Exception {
        var workers = Executors.newSingleThreadExecutor();
        var deadlines = Executors.newSingleThreadScheduledExecutor();
        try {
            var streamMvc = MockMvcBuilders.standaloneSetup(
                    new TutorHintController(service, workers, deadlines, Duration.ofSeconds(10)))
                    .setControllerAdvice(new AiExceptionHandler()).build();
            var evidence = List.of(new TutorHintResponse.HintEvidence("加工", "命名", "动宾短语", 0.9));
            var prepared = new TutorHintService.PreparedHint(
                    "加工如何命名", 3, true, evidence, null, false, "GRAPH_GROUNDED_MODEL",
                    "prompt", "system");
            when(service.prepareHint(any())).thenReturn(prepared);
            when(service.streamLevelThree(prepared)).thenReturn(Flux.just("加工应采用", "动宾短语命名。"));

            MvcResult started = streamMvc.perform(post("/api/ai/tutor/hint/stream")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"加工如何命名\",\"level\":3}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            started.getAsyncResult(5000);
            String body = streamMvc.perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Accel-Buffering", "no"))
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(body).contains("event:status").contains("event:evidence")
                    .contains("event:delta").contains("加工应采用").contains("动宾短语命名。")
                    .contains("event:done").contains("GRAPH_GROUNDED_MODEL")
                    .doesNotContain("\"prompt\"");
        } finally {
            workers.shutdownNow();
            deadlines.shutdownNow();
        }
    }

    @Test void streamsImmediateLevelOneTemplateWithoutModelCall() throws Exception {
        var workers = Executors.newSingleThreadExecutor();
        var deadlines = Executors.newSingleThreadScheduledExecutor();
        try {
            var streamMvc = MockMvcBuilders.standaloneSetup(
                    new TutorHintController(service, workers, deadlines, Duration.ofSeconds(10)))
                    .setControllerAdvice(new AiExceptionHandler()).build();
            var evidence = List.of(new TutorHintResponse.HintEvidence("加工", "命名", "动宾短语", 0.9));
            var prepared = new TutorHintService.PreparedHint(
                    "加工如何命名", 1, true, evidence, "思考方向：先定位实体。", true, "GRAPH_DIRECTION",
                    null, null);
            when(service.prepareHint(any())).thenReturn(prepared);

            MvcResult started = streamMvc.perform(post("/api/ai/tutor/hint/stream")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"加工如何命名\",\"level\":1}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            started.getAsyncResult(5000);
            String body = streamMvc.perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(body).contains("event:evidence").contains("思考方向：先定位实体。")
                    .contains("event:done").contains("GRAPH_DIRECTION");
            verify(service, never()).streamLevelThree(any());
        } finally {
            workers.shutdownNow();
            deadlines.shutdownNow();
        }
    }

    @Test void emitsErrorEventWhenLevelThreeStreamProducesEmptyOutput() throws Exception {
        var workers = Executors.newSingleThreadExecutor();
        var deadlines = Executors.newSingleThreadScheduledExecutor();
        try {
            var streamMvc = MockMvcBuilders.standaloneSetup(
                    new TutorHintController(service, workers, deadlines, Duration.ofSeconds(10)))
                    .setControllerAdvice(new AiExceptionHandler()).build();
            var evidence = List.of(new TutorHintResponse.HintEvidence("加工", "命名", "动宾短语", 0.9));
            var prepared = new TutorHintService.PreparedHint(
                    "加工如何命名", 3, true, evidence, null, false, "GRAPH_GROUNDED_MODEL",
                    "prompt", "system");
            when(service.prepareHint(any())).thenReturn(prepared);
            when(service.streamLevelThree(prepared)).thenReturn(Flux.empty());

            MvcResult started = streamMvc.perform(post("/api/ai/tutor/hint/stream")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"加工如何命名\",\"level\":3}"))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            started.getAsyncResult(5000);
            String body = streamMvc.perform(asyncDispatch(started))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertThat(body).contains("event:error").doesNotContain("event:done");
        } finally {
            workers.shutdownNow();
            deadlines.shutdownNow();
        }
    }

    @Test void rejectsInvalidHintLevelOnStreamEndpoint() throws Exception {
        mvc.perform(post("/api/ai/tutor/hint/stream").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"问题\",\"level\":0}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
