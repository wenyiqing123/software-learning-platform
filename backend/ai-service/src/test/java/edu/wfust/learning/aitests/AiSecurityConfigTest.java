package edu.wfust.learning.aitests;

import edu.wfust.learning.ai.security.*;
import edu.wfust.learning.common.AuthRevocationKeys;
import io.jsonwebtoken.Jwts;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AiSecurityConfigTest {
    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfiguration.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class)).build();
    }
    @AfterEach void close() { context.close(); }

    @Test void errorDispatchPreservesServiceUnavailableInsteadOfBecomingUnauthorized() throws Exception {
        mvc.perform(get("/error").with(request -> { request.setDispatcherType(DispatcherType.ERROR); return request; })
                .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 503)).andExpect(status().isServiceUnavailable());
    }
    @Test void directRequestsToErrorAreStillAuthenticated() throws Exception {
        mvc.perform(get("/error")).andExpect(status().isUnauthorized());
    }
    @Test void normalAiRequestsRemainAuthenticated() throws Exception {
        mvc.perform(get("/api/ai/guarded")).andExpect(status().isUnauthorized());
    }
    @Test void matrixHealthIsIntentionallyPublicForLocalStartupChecks() throws Exception {
        mvc.perform(get("/api/ai/matrix-health")).andExpect(status().isOk());
    }
    @Test void feynmanEvaluateAndTuteeEndpointsRequireStudentRole() throws Exception {
        for (String endpoint : java.util.List.of(
                "/api/ai/feynman/evaluate",
                "/api/ai/feynman/tutee/challenge",
                "/api/ai/feynman/tutee/verify")) {
            mvc.perform(post(endpoint)).andExpect(status().isUnauthorized());
            mvc.perform(post(endpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(endpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
    }
    @Test void microLessonRequiresAdminEvenWithInternalToken() throws Exception {
        mvc.perform(post("/api/ai/micro-lesson")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/micro-lesson").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/micro-lesson")
                        .header("Authorization", "Bearer student-jwt")
                        .header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER, "internal-secret"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/micro-lesson").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());
    }
    @Test void compareEndpointsBlockDirectStudentAndAllowAdminOrInternalExperimentCall() throws Exception {
        mvc.perform(post("/api/ai/compare")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/compare").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/compare/qwen-matrix").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/compare")
                        .header("Authorization", "Bearer student-jwt")
                        .header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER, "internal-secret"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/ai/compare/qwen-matrix")
                        .header("Authorization", "Bearer student-jwt")
                        .header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER, "internal-secret"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/ai/compare").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());
    }
    @Test void wrongQuestionAnalyzeRequiresStudentRole() throws Exception {
        mvc.perform(post("/api/ai/wrong-question/analyze").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/wrong-question/analyze").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());

        for (String endpoint : java.util.List.of(
                "/api/ai/ask",
                "/api/ai/ask/stream",
                "/api/ai/tutor/hint",
                "/api/ai/tutor/hint/stream",
                "/api/ai/tutor/jol-calibration")) {
            mvc.perform(post(endpoint)).andExpect(status().isUnauthorized());
            mvc.perform(post(endpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(endpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
    }
    @Test void hitlEndpointsRequireStudentRoleAndBlockAdminOrAnonymous() throws Exception {
        mvc.perform(get("/api/ai/hitl/proposals")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/hitl/proposals").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/hitl/proposals").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/ai/hitl/proposals/hitl_123456/approve")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/hitl/proposals/hitl_123456/approve").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/hitl/proposals/hitl_123456/approve").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());
    }
    @Test void adminAgentObservabilityRequiresAdminRole() throws Exception {
        mvc.perform(get("/api/ai/admin/agent-observability/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/admin/agent-observability/overview").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/admin/agent-observability/overview").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/ai/admin/agent-observability/golden-eval/latest")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/admin/agent-observability/golden-eval/latest").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/admin/agent-observability/golden-eval/latest").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/ai/admin/agent-observability/golden-eval/run")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/admin/agent-observability/golden-eval/run").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/admin/agent-observability/golden-eval/run").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/admin/ppt-pipeline/jobs").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isOk());
    }
    @Test void workspaceEndpointsRequireStudentRoleAndBlockAdminOrAnonymous() throws Exception {
        mvc.perform(get("/api/ai/workspace/sess-1/files")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/workspace/sess-1/files").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/workspace/sess-1/files").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/ai/memory")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/memory").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/ai/memory").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/ai/memory/interaction")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/ai/memory/interaction").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/ai/memory/interaction").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/ai/memory")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/ai/memory").header("Authorization", "Bearer admin-jwt"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/ai/memory").header("Authorization", "Bearer student-jwt"))
                .andExpect(status().isOk());
    }
    @Test void runControlEndpointsRequireStudentRoleAndBlockAdminOrAnonymous() throws Exception {
        for (String getEndpoint : java.util.List.of("/api/ai/runs/run_test_1/checkpoints")) {
            mvc.perform(get(getEndpoint)).andExpect(status().isUnauthorized());
            mvc.perform(get(getEndpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(get(getEndpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
        for (String postEndpoint : java.util.List.of("/api/ai/runs/run_test_1/steer", "/api/ai/runs/run_test_1/resume")) {
            mvc.perform(post(postEndpoint)).andExpect(status().isUnauthorized());
            mvc.perform(post(postEndpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(postEndpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
    }
    @Test void stage10And11EndpointsEnforceStrictRoleBoundaries() throws Exception {
        for (String postEndpoint : java.util.List.of(
                "/api/ai/concept-map/evaluate",
                "/api/ai/case-rubric/generate",
                "/api/ai/case-rubric/evaluate",
                "/api/ai/debate/start",
                "/api/ai/debate/verdict",
                "/api/ai/code-clinic/evaluate",
                "/api/ai/faded-example/generate",
                "/api/ai/faded-example/verify",
                "/api/ai/workspace/mmd-diagnose",
                "/api/ai/tutor/counterfactual/generate",
                "/api/ai/tutor/counterfactual/verify",
                "/api/ai/blackbox-lab/evaluate",
                "/api/ai/srs-clinic/evaluate",
                "/api/ai/parsons/generate",
                "/api/ai/parsons/verify")) {
            mvc.perform(post(postEndpoint)).andExpect(status().isUnauthorized());
            mvc.perform(post(postEndpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(postEndpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
        for (String getEndpoint : java.util.List.of(
                "/api/ai/code-clinic/cases",
                "/api/ai/debate/topics",
                "/api/ai/blackbox-lab/cases",
                "/api/ai/srs-clinic/cases",
                "/api/ai/memory/dialogue-trajectory")) {
            mvc.perform(get(getEndpoint)).andExpect(status().isUnauthorized());
            mvc.perform(get(getEndpoint).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(get(getEndpoint).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isOk());
        }
        for (String adminPost : java.util.List.of(
                "/api/ai/admin/question-bank/generate-drafts",
                "/api/ai/admin/teacher-qa-graph/draft-reply",
                "/api/ai/admin/agent-observability/simulacra/run")) {
            mvc.perform(post(adminPost)).andExpect(status().isUnauthorized());
            mvc.perform(post(adminPost).header("Authorization", "Bearer student-jwt"))
                    .andExpect(status().isForbidden());
            mvc.perform(post(adminPost).header("Authorization", "Bearer admin-jwt"))
                    .andExpect(status().isOk());
        }
    }
    @Test void revokedOrInvalidRoleOrNonNumericSubjectTokenGetsUnauthorized() throws Exception {
        mvc.perform(get("/api/ai/guarded").header("Authorization", "Bearer revoked-jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/guarded").header("Authorization", "Bearer bad-subject-jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/ai/guarded").header("Authorization", "Bearer bad-role-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @org.springframework.boot.test.context.TestConfiguration @EnableWebSecurity @EnableWebMvc @Import(AiSecurityConfig.class)
    static class TestConfiguration {
        @Bean AiJwtFilter jwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            var adminClaims = Jwts.claims().subject("1").add("role", "ADMIN").build();
            var studentClaims = Jwts.claims().subject("9").add("role", "STUDENT").build();
            var revokedClaims = Jwts.claims().subject("9").add("role", "STUDENT").build();
            when(jwt.parse("admin-jwt")).thenReturn(adminClaims);
            when(jwt.parse("student-jwt")).thenReturn(studentClaims);
            when(jwt.parse("revoked-jwt")).thenReturn(revokedClaims);
            when(jwt.parse("bad-subject-jwt")).thenReturn(Jwts.claims().subject("student-x").add("role", "STUDENT").build());
            when(jwt.parse("bad-role-jwt")).thenReturn(Jwts.claims().subject("9").add("role", "SUPER_ADMIN").build());

            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            when(checker.isRevoked("revoked-jwt", revokedClaims)).thenReturn(true);
            return new AiJwtFilter(jwt, checker, "internal-secret");
        }
        @Bean ErrorEndpoint endpoint() { return new ErrorEndpoint(); }
    }

    @RestController static class ErrorEndpoint {
        @GetMapping("/error") ResponseEntity<Void> error(HttpServletRequest request) {
            Integer code = (Integer) request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
            return ResponseEntity.status(code == null ? 500 : code).build();
        }
        @GetMapping("/api/ai/guarded") String guarded() { return "guarded"; }
        @GetMapping("/api/ai/matrix-health") String matrixHealth() { return "ok"; }
        @PostMapping("/api/ai/feynman/evaluate") String feynman() { return "ok"; }
        @PostMapping("/api/ai/feynman/tutee/challenge") String feynmanTuteeChallenge() { return "ok"; }
        @PostMapping("/api/ai/feynman/tutee/verify") String feynmanTuteeVerify() { return "ok"; }
        @PostMapping("/api/ai/micro-lesson") String microLesson() { return "ok"; }
        @PostMapping("/api/ai/compare") String compare() { return "ok"; }
        @PostMapping("/api/ai/compare/qwen-matrix") String compareMatrix() { return "ok"; }
        @PostMapping("/api/ai/wrong-question/analyze") String wrongAnalyze() { return "ok"; }
        @PostMapping("/api/ai/ask") String ask() { return "ok"; }
        @PostMapping("/api/ai/ask/stream") String askStream() { return "ok"; }
        @PostMapping("/api/ai/tutor/hint") String tutorHint() { return "ok"; }
        @PostMapping("/api/ai/tutor/hint/stream") String tutorHintStream() { return "ok"; }
        @PostMapping("/api/ai/tutor/jol-calibration") String tutorJolCalibration() { return "ok"; }
        @GetMapping("/api/ai/hitl/proposals") String hitlList() { return "[]"; }
        @PostMapping("/api/ai/hitl/proposals/{proposalId}/approve") String hitlApprove(@PathVariable String proposalId) { return "ok"; }
        @GetMapping("/api/ai/admin/agent-observability/overview") String adminObsOverview() { return "{}"; }
        @GetMapping("/api/ai/admin/agent-observability/golden-eval/latest") String adminGoldenLatest() { return "{}"; }
        @PostMapping("/api/ai/admin/agent-observability/golden-eval/run") String adminGoldenRun() { return "{}"; }
        @GetMapping("/api/ai/admin/ppt-pipeline/jobs") String adminPptJobs() { return "[]"; }
        @GetMapping("/api/ai/workspace/{sessionId}/files") String workspaceFiles(@PathVariable String sessionId) { return "{}"; }
        @GetMapping("/api/ai/memory") String memoryGet() { return "{}"; }
        @PostMapping("/api/ai/memory/interaction") String memoryInteract() { return "{}"; }
        @DeleteMapping("/api/ai/memory") String memoryClear() { return "{}"; }
        @PostMapping("/api/ai/runs/{runId}/steer") String runSteer(@PathVariable String runId) { return "{}"; }
        @GetMapping("/api/ai/runs/{runId}/checkpoints") String runCheckpoints(@PathVariable String runId) { return "{}"; }
        @PostMapping("/api/ai/runs/{runId}/resume") String runResume(@PathVariable String runId) { return "ok"; }
        @PostMapping("/api/ai/concept-map/evaluate") String conceptMapEval() { return "{}"; }
        @PostMapping("/api/ai/case-rubric/generate") String caseRubricGen() { return "{}"; }
        @PostMapping("/api/ai/case-rubric/evaluate") String caseRubricEval() { return "{}"; }
        @PostMapping("/api/ai/debate/start") String debateStart() { return "{}"; }
        @PostMapping("/api/ai/debate/verdict") String debateVerdict() { return "{}"; }
        @GetMapping("/api/ai/code-clinic/cases") String clinicCases() { return "[]"; }
        @PostMapping("/api/ai/code-clinic/evaluate") String clinicEval() { return "{}"; }
        @PostMapping("/api/ai/faded-example/generate") String fadedGen() { return "{}"; }
        @PostMapping("/api/ai/faded-example/verify") String fadedVerify() { return "{}"; }
        @PostMapping("/api/ai/workspace/mmd-diagnose") String mmdDiag() { return "{}"; }
        @PostMapping("/api/ai/tutor/counterfactual/generate") String cfGen() { return "{}"; }
        @PostMapping("/api/ai/tutor/counterfactual/verify") String cfVerify() { return "{}"; }
        @GetMapping("/api/ai/blackbox-lab/cases") String bbCases() { return "[]"; }
        @PostMapping("/api/ai/blackbox-lab/evaluate") String bbEval() { return "{}"; }
        @GetMapping("/api/ai/srs-clinic/cases") String srsCases() { return "[]"; }
        @PostMapping("/api/ai/srs-clinic/evaluate") String srsEval() { return "{}"; }
        @PostMapping("/api/ai/parsons/generate") String parsonsGen() { return "{}"; }
        @PostMapping("/api/ai/parsons/verify") String parsonsVerify() { return "{}"; }
        @GetMapping("/api/ai/debate/topics") String debateTopics() { return "[]"; }
        @GetMapping("/api/ai/memory/dialogue-trajectory") String dialogueTrajectory() { return "{}"; }
        @PostMapping("/api/ai/admin/question-bank/generate-drafts") String qbDrafts() { return "{}"; }
        @PostMapping("/api/ai/admin/teacher-qa-graph/draft-reply") String qaDraftReply() { return "{}"; }
        @PostMapping("/api/ai/admin/agent-observability/simulacra/run") String simulacraRun() { return "{}"; }
    }
}
