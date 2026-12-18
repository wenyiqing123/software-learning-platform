package edu.wfust.learning.ai.agent.workspace;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.LearningWriteClient;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.SaveWorkspaceNoteRequest;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.SaveWorkspaceNoteResponse;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileListResponse;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import jakarta.validation.Valid;
import org.slf4j.MDC;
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
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 学生专属会话沙箱工作区文件 REST 接口：
 * - 双重角色限流 + 强学生 userId 归属隔离（跨学生 403、管理员 403、匿名 401）；
 * - 下载固定 Content-Type: text/plain; charset=utf-8 与 nosniff 防嗅探。
 */
@RestController
@RequestMapping("/api/ai/workspace")
@PreAuthorize("hasRole('STUDENT')")
@Validated
public class WorkspaceController {
    private static final int MAX_NOTE_CONTENT_CHARS = 10000;

    private final SessionWorkspaceFileService fileService;
    private final LearningWriteClient writeClient;

    public WorkspaceController(SessionWorkspaceFileService fileService, LearningWriteClient writeClient) {
        this.fileService = fileService;
        this.writeClient = writeClient;
    }

    @GetMapping("/{sessionId}/files")
    public WorkspaceFileListResponse listFiles(
            Authentication authentication,
            @PathVariable String sessionId
    ) {
        String userId = requireStudentId(authentication);
        return fileService.listFiles(userId, sessionId);
    }

    @GetMapping("/{sessionId}/files/{filename}/download")
    public ResponseEntity<byte[]> downloadFile(
            Authentication authentication,
            @PathVariable String sessionId,
            @PathVariable String filename
    ) {
        String userId = requireStudentId(authentication);
        String validFilename = SessionWorkspaceFileService.validateFilename(filename);
        byte[] content = fileService.readDownloadBytes(userId, sessionId, validFilename);

        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(validFilename, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .body(content);
    }

    @DeleteMapping("/{sessionId}/files/{filename}")
    public WorkspaceFileListResponse deleteFile(
            Authentication authentication,
            @PathVariable String sessionId,
            @PathVariable String filename
    ) {
        String userId = requireStudentId(authentication);
        String validFilename = SessionWorkspaceFileService.validateFilename(filename);
        return fileService.deleteFile(userId, sessionId, validFilename);
    }

    @DeleteMapping("/{sessionId}")
    public WorkspaceFileListResponse deleteSessionWorkspace(
            Authentication authentication,
            @PathVariable String sessionId
    ) {
        String userId = requireStudentId(authentication);
        return fileService.deleteSessionWorkspace(userId, sessionId);
    }

    @PostMapping("/{sessionId}/files/{filename}/save-note")
    public SaveWorkspaceNoteResponse saveToNotes(
            Authentication authentication,
            @PathVariable String sessionId,
            @PathVariable String filename,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody SaveWorkspaceNoteRequest request
    ) {
        String userId = requireStudentId(authentication);
        if (request == null || request.courseId() == null || request.courseId() <= 0
                || request.knowledgePointId() == null || request.knowledgePointId() <= 0) {
            throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST,
                    "转存笔记必须指定所属课程（courseId）与目标知识点（knowledgePointId）。", true);
        }
        String validFilename = SessionWorkspaceFileService.validateFilename(filename);
        String rawContent = fileService.readFile(userId, sessionId, validFilename);
        String boundedContent = rawContent.length() > MAX_NOTE_CONTENT_CHARS
                ? rawContent.substring(0, MAX_NOTE_CONTENT_CHARS - 24) + "\n\n（正文已截断至 10000 字）"
                : rawContent;
        String defaultTitle = stripExtension(validFilename);
        String effectiveTitle = (request.title() == null || request.title().isBlank())
                ? defaultTitle
                : request.title().trim();
        List<String> tags = request.tags() == null || request.tags().isEmpty()
                ? List.of("工作区产物")
                : request.tags();

        LearningWriteClient.ExecutionOutcome outcome = writeClient.createNoteFromWorkspace(
                request.knowledgePointId(),
                effectiveTitle,
                boundedContent,
                tags,
                authorization,
                MDC.get(TraceHeaders.MDC_KEY)
        );
        return new SaveWorkspaceNoteResponse(
                outcome.resourceId(),
                effectiveTitle,
                outcome.targetPath(),
                outcome.resultSummary()
        );
    }

    private static String stripExtension(String filename) {
        int idx = filename.lastIndexOf('.');
        return idx > 0 ? filename.substring(0, idx) : filename;
    }

    private static String requireStudentId(Authentication authentication) {
        if (authentication == null || authentication.getName() == null || authentication.getName().isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, ErrorCodes.UNAUTHORIZED, "请先登录后再访问学习工作区。", true);
        }
        return authentication.getName().trim();
    }
}
