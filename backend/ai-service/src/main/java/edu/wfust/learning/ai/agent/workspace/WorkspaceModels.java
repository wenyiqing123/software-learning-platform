package edu.wfust.learning.ai.agent.workspace;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 学习助手会话级隔离沙箱工作区文件 DTO 与请求/响应契约。
 */
public final class WorkspaceModels {
    private WorkspaceModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WorkspaceFileRevision(
            int revision,
            String action,
            String summary,
            String diffPreview,
            int addedLines,
            int removedLines,
            String updatedAt
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WorkspaceFileView(
            String filename,
            String extension,
            long sizeBytes,
            int revision,
            String summary,
            String content,
            String lastDiffPreview,
            int addedLines,
            int removedLines,
            List<WorkspaceFileRevision> revisions,
            String updatedAt
    ) {
        public WorkspaceFileView {
            revisions = revisions == null ? List.of() : List.copyOf(revisions);
        }
    }

    public record WorkspaceFileListResponse(
            String sessionId,
            long totalBytes,
            int fileCount,
            int maxFiles,
            long maxSessionBytes,
            List<WorkspaceFileView> files
    ) {
        public WorkspaceFileListResponse {
            files = files == null ? List.of() : List.copyOf(files);
        }
    }

    public record WorkspaceSseEvent(
            String sessionId,
            String filename,
            String action,
            int revision,
            long sizeBytes,
            String summary,
            String diffPreview,
            int addedLines,
            int removedLines,
            String updatedAt
    ) {
        public Map<String, Object> toSseMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("sessionId", sessionId);
            map.put("filename", filename);
            map.put("action", action);
            map.put("revision", revision);
            map.put("sizeBytes", sizeBytes);
            map.put("summary", summary);
            map.put("diffPreview", diffPreview == null ? "" : diffPreview);
            map.put("addedLines", addedLines);
            map.put("removedLines", removedLines);
            map.put("updatedAt", updatedAt);
            return Map.copyOf(map);
        }
    }

    public record WorkspaceWriteResult(
            WorkspaceFileView file,
            WorkspaceSseEvent sseEvent
    ) {
    }

    public record SaveWorkspaceNoteRequest(
            @NotNull(message = "请选择所属课程") @Positive(message = "课程 ID 无效") Long courseId,
            @NotNull(message = "请选择关联知识点") @Positive(message = "知识点 ID 无效") Long knowledgePointId,
            @Positive(message = "学习小节 ID 无效") Long sectionId,
            @Size(max = 160, message = "笔记标题不超过 160 字") String title,
            @Size(max = 10, message = "标签数量不超过 10 个") List<@Size(max = 24, message = "单个标签不超过 24 字") String> tags
    ) {
    }

    public record SaveWorkspaceNoteResponse(
            Long noteId,
            String title,
            String targetPath,
            String summary
    ) {
    }
}
