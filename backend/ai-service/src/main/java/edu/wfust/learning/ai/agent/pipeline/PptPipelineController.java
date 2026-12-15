package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.CommitDraftRequest;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PipelineCommitOutcome;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobSummary;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.PptPipelineJobView;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineOrchestrator.ExportedTriplesFile;
import edu.wfust.learning.common.ErrorCodes;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 管理端 PPT 智能建课（上传 -> iter2 抽取/草案编排 -> 可视化审校 -> Space 3 受控入库）REST 与 SSE 控制器：
 * 严格限定 ADMIN 角色（匿名 401、学生 403）。
 */
@RestController
@RequestMapping("/api/ai/admin/ppt-pipeline")
@PreAuthorize("hasRole('ADMIN')")
@Validated
public class PptPipelineController {
    private static final Pattern JOB_ID_PATTERN = Pattern.compile("^ppt_[A-Za-z0-9_-]{6,64}$");

    private final PptPipelineOrchestrator orchestrator;

    public PptPipelineController(PptPipelineOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @PostMapping(value = "/jobs", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PptPipelineJobSummary> createJob(
            Authentication authentication,
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "subjectName", required = false) String subjectName,
            @RequestParam(value = "mode", required = false) String mode,
            @RequestParam(value = "existingCourseId", required = false) Long existingCourseId,
            @RequestParam(value = "targetSpaceId", defaultValue = "3") int targetSpaceId,
            @RequestParam(value = "courseCode", required = false) String courseCode,
            @RequestParam(value = "courseTitle", required = false) String courseTitle,
            @RequestParam(value = "term", required = false) String term,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "versionName", required = false) String versionName
    ) {
        String adminId = requireAdminId(authentication);
        PptPipelineJobSummary summary = orchestrator.startMultipartJob(
                adminId, file, subjectName, mode, existingCourseId, targetSpaceId,
                courseCode, courseTitle, term, description, versionName);
        return ResponseEntity.accepted().body(summary);
    }

    @GetMapping("/jobs")
    public List<PptPipelineJobSummary> listJobs(Authentication authentication) {
        return orchestrator.listJobs(requireAdminId(authentication));
    }

    @GetMapping("/jobs/{jobId}")
    public PptPipelineJobView getJob(
            Authentication authentication,
            @PathVariable String jobId
    ) {
        return orchestrator.getJob(requireAdminId(authentication), validateJobId(jobId));
    }

    @GetMapping(value = "/jobs/{jobId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamJob(
            Authentication authentication,
            @PathVariable String jobId,
            HttpServletResponse response
    ) {
        if (response != null) {
            response.setHeader("X-Accel-Buffering", "no");
        }
        return orchestrator.streamJob(requireAdminId(authentication), validateJobId(jobId));
    }

    @PostMapping("/jobs/{jobId}/commit")
    public PipelineCommitOutcome commitJob(
            Authentication authentication,
            @PathVariable String jobId,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody(required = false) CommitDraftRequest request
    ) {
        return orchestrator.commitJob(requireAdminId(authentication), validateJobId(jobId), request, authorization);
    }

    @DeleteMapping("/jobs/{jobId}")
    public Map<String, Object> cancelJob(
            Authentication authentication,
            @PathVariable String jobId
    ) {
        return orchestrator.cancelJob(requireAdminId(authentication), validateJobId(jobId));
    }

    @GetMapping("/jobs/{jobId}/pending-triples/export")
    public ResponseEntity<byte[]> exportPendingTriples(
            Authentication authentication,
            @PathVariable String jobId,
            @RequestParam(value = "format", defaultValue = "json") String format
    ) {
        ExportedTriplesFile exported = orchestrator.exportPendingTriples(
                requireAdminId(authentication), validateJobId(jobId), format);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(exported.filename(), StandardCharsets.UTF_8)
                .build());
        headers.add("X-Content-Type-Options", "nosniff");
        headers.setContentType(MediaType.parseMediaType(exported.contentType()));
        return ResponseEntity.ok().headers(headers).body(exported.content());
    }

    private static String validateJobId(String jobId) {
        if (jobId == null || !JOB_ID_PATTERN.matcher(jobId.trim()).matches()) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "PPT 建课任务编号格式无效。", true);
        }
        return jobId.trim();
    }

    private static String requireAdminId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录管理员账号。", true);
        }
        return authentication.getName().trim();
    }
}
