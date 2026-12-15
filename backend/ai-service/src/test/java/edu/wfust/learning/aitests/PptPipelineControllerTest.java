package edu.wfust.learning.aitests;

import edu.wfust.learning.ai.AiExceptionHandler;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineController;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineCommitOutcome;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptJobStatus;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobSummary;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobView;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineOrchestrator;
import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import edu.wfust.learning.ai.security.AiTokenRevocationChecker;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PptPipelineControllerTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;
    private PptPipelineOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfig.class);
        context.refresh();
        orchestrator = context.getBean(PptPipelineOrchestrator.class);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    @Test
    void enforcesAdminOnlyRoleAndHandlesAcceptedJobCommitStreamAndExport() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "software_ch1.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "PK\u0003\u0004dummy".getBytes(StandardCharsets.UTF_8)
        );
        var summary = new PptPipelineJobSummary(
                "ppt_ctrl_123456",
                PptJobStatus.QUEUED,
                5,
                "QUEUED",
                "任务已入队",
                "software_ch1.pptx",
                "软件工程",
                3,
                "2026-12-15T10:00:00Z",
                "2026-12-15T10:00:00Z",
                "2026-12-16T10:00:00Z",
                null,
                null
        );
        var view = new PptPipelineJobView(
                "ppt_ctrl_123456",
                PptJobStatus.PENDING_REVIEW,
                100,
                "PENDING_REVIEW",
                "待审校",
                "software_ch1.pptx",
                "软件工程",
                3,
                "trace-ctrl-1",
                "2026-12-15T10:00:00Z",
                "2026-12-15T10:00:05Z",
                "2026-12-16T10:00:00Z",
                null,
                null,
                null,
                List.of()
        );
        var outcome = new PipelineCommitOutcome(
                88L, "SE-101", "软件工程导论", 3, 1, 2, 2, 12L, "DRAFT", 3,
                "SYNCED", "已写入 Space 3", 3, 2, 0, List.of(), List.of()
        );

        when(orchestrator.startMultipartJob(eq("1"), any(), any(), any(), any(), anyInt(), any(), any(), any(), any(), any()))
                .thenReturn(summary);
        when(orchestrator.listJobs("1")).thenReturn(List.of(summary));
        when(orchestrator.getJob("1", "ppt_ctrl_123456")).thenReturn(view);
        when(orchestrator.streamJob("1", "ppt_ctrl_123456")).thenReturn(new SseEmitter(1000L));
        when(orchestrator.commitJob(eq("1"), eq("ppt_ctrl_123456"), any(), any())).thenReturn(outcome);
        when(orchestrator.cancelJob("1", "ppt_ctrl_123456")).thenReturn(Map.of("jobId", "ppt_ctrl_123456", "cancelled", true));
        when(orchestrator.exportPendingTriples("1", "ppt_ctrl_123456", "csv"))
                .thenReturn(new PptPipelineOrchestrator.ExportedTriplesFile(
                        "pending-triples-ppt_ctrl_123456.csv",
                        "text/csv;charset=UTF-8",
                        "\uFEFFsubject,predicate,object\n".getBytes(StandardCharsets.UTF_8)
                ));

        // 匿名 401
        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456/commit")).andExpect(status().isUnauthorized());

        // 学生 403
        mvc.perform(multipart("/api/ai/admin/ppt-pipeline/jobs").file(file)
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456/commit")
                        .header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());

        // 管理员正常创建（202 Accepted）、查询、推流、提交、导出、取消
        mvc.perform(multipart("/api/ai/admin/ppt-pipeline/jobs")
                        .file(file)
                        .param("subjectName", "软件工程")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobId").value("ppt_ctrl_123456"))
                .andExpect(jsonPath("$.status").value("QUEUED"));

        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].jobId").value("ppt_ctrl_123456"));

        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"));

        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456/stream")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Accel-Buffering", "no"));

        mvc.perform(post("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456/commit")
                        .header("Authorization", "Bearer admin-jwt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courseId").value(88))
                .andExpect(jsonPath("$.graphSyncStatus").value("SYNCED"));

        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456/pending-triples/export?format=csv")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(content().string(containsString("subject,predicate,object")));

        mvc.perform(delete("/api/ai/admin/ppt-pipeline/jobs/ppt_ctrl_123456")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancelled").value(true));

        // 非法 jobId 参数返回 400
        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs/bad_id")
                        .header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isBadRequest());
    }

    @org.springframework.boot.test.context.TestConfiguration
    @EnableWebSecurity
    @EnableWebMvc
    @Import({AiSecurityConfig.class, AiExceptionHandler.class})
    static class TestConfig {
        @Bean
        AiJwtFilter aiJwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            when(jwt.parse("admin-jwt")).thenReturn(Jwts.claims().subject("1").add("role", "ADMIN").build());
            when(jwt.parse("student-jwt")).thenReturn(Jwts.claims().subject("9").add("role", "STUDENT").build());
            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            return new AiJwtFilter(jwt, checker, "internal-secret");
        }

        @Bean
        PptPipelineOrchestrator pptPipelineOrchestrator() {
            return mock(PptPipelineOrchestrator.class);
        }

        @Bean
        PptPipelineController pptPipelineController(PptPipelineOrchestrator orchestrator) {
            return new PptPipelineController(orchestrator);
        }
    }
}
