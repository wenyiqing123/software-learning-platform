package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;

public record AnswerRequest(@Size(max = 2000) String question, QaMode mode,
                            @Size(max = 10) List<@NotBlank @Size(max = 2000) String> historyMessages,
                            @Size(max = 20) List<@NotBlank @Size(max = 200) String> historyEntities,
                            @Size(max = 10) List<@NotBlank @Size(max = 200) String> entities,
                            @Size(max = 5) List<@Valid AttachmentInput> attachments,
                            @Size(max = 64) String sessionId,
                            Boolean socraticMode,
                            @Size(max = 32) String intentHint,
                            @Size(max = 3) List<@Valid LocalFileContextInput> localFiles,
                            @Size(max = 32) String pedagogicalOverride) {
    public record AttachmentInput(
            @Size(max = 200) String id,
            @NotBlank @Size(max = 255) String name,
            @Size(max = 32) String category,
            @Size(max = 32) String extension,
            @Size(max = 128) String mimeType,
            @Size(max = 15000) String extractedText,
            @Size(max = 1500000) String imageDataUrl
    ) {
        public boolean hasImage() {
            return imageDataUrl != null && imageDataUrl.startsWith("data:image/") && imageDataUrl.contains(";base64,");
        }

        public boolean hasText() {
            return extractedText != null && !extractedText.isBlank();
        }
    }

    /** 来自浏览器 File System Access API 授权目录的受限本机文件上下文（绝不包含本机绝对路径）。 */
    public record LocalFileContextInput(
            @NotBlank @Size(max = 120) String filename,
            @Size(max = 16) String extension,
            @NotBlank @Size(max = 15000) String content,
            @Size(max = 64) String sha256
    ) {
    }

    public AnswerRequest {
        question = question == null ? "" : question;
        if (mode == null) mode = QaMode.RANKED;
        historyMessages = historyMessages == null ? List.of() : List.copyOf(historyMessages);
        historyEntities = historyEntities == null ? List.of() : List.copyOf(historyEntities);
        entities = entities == null ? List.of() : List.copyOf(entities);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        sessionId = sessionId == null || sessionId.isBlank() ? null : sessionId.trim();
        intentHint = intentHint == null || intentHint.isBlank() ? null : intentHint.trim();
        localFiles = localFiles == null ? List.of() : List.copyOf(localFiles);
        pedagogicalOverride = normalizePedagogicalOverride(pedagogicalOverride);
    }

    private static String normalizePedagogicalOverride(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "AUTO", "DIRECT_EXPLAIN", "TARGETED_PROBE",
                 "SOCRATIC", "ERROR_DIAGNOSIS", "ANALOGY", "EXAM_SPRINT" -> upper;
            default -> null;
        };
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities,
                         List<AttachmentInput> attachments, String sessionId, Boolean socraticMode,
                         String intentHint, List<LocalFileContextInput> localFiles) {
        this(question, mode, historyMessages, historyEntities, entities, attachments, sessionId, socraticMode, intentHint, localFiles, null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities,
                         List<AttachmentInput> attachments, String sessionId, Boolean socraticMode) {
        this(question, mode, historyMessages, historyEntities, entities, attachments, sessionId, socraticMode, null, List.of(), null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities,
                         List<AttachmentInput> attachments) {
        this(question, mode, historyMessages, historyEntities, entities, attachments, null, null, null, List.of(), null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities) {
        this(question, mode, historyMessages, historyEntities, entities, List.of(), null, null, null, List.of(), null);
    }

    public AnswerRequest(String question, QaMode mode) {
        this(question, mode, List.of(), List.of(), List.of(), List.of(), null, null, null, List.of(), null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages, List<String> historyEntities) {
        this(question, mode, historyMessages, historyEntities, List.of(), List.of(), null, null, null, List.of(), null);
    }

    @AssertTrue(message = "问题不能为空")
    public boolean isQuestionOrAttachmentsPresent() {
        return !question.isBlank() || !attachments.isEmpty() || !localFiles.isEmpty();
    }

    @AssertTrue(message = "单次提问携带的附件与本机文件合计不能超过 5 份")
    public boolean isCombinedFileCountWithinLimit() {
        return attachments.size() + localFiles.size() <= 5;
    }

    @AssertTrue(message = "本机文件上下文仅支持安全文件名与 .md / .mmd / .csv / .txt 后缀")
    public boolean isLocalFilesSafe() {
        for (LocalFileContextInput file : localFiles) {
            if (file == null || !SessionWorkspaceFileService.isSafeWorkspaceFilename(file.filename())) {
                return false;
            }
            if (file.extension() != null && !file.extension().isBlank()) {
                String cleanExt = file.extension().trim().toLowerCase(Locale.ROOT);
                if (!cleanExt.startsWith(".")) {
                    cleanExt = "." + cleanExt;
                }
                if (!file.filename().trim().toLowerCase(Locale.ROOT).endsWith(cleanExt)) {
                    return false;
                }
            }
        }
        return true;
    }

    public boolean hasAttachments() {
        return !attachments.isEmpty();
    }

    public boolean hasLocalFiles() {
        return !localFiles.isEmpty();
    }

    public String effectiveQuestion() {
        if (!question.isBlank()) {
            return question;
        }
        if (!localFiles.isEmpty()) {
            return "请对照课程知识图谱审阅我引用的本机学习文档，指出潜在概念偏差或遗漏并提出修订建议。";
        }
        return "请结合我上传的文件和图片内容，进行清晰详细的解析并总结核心要点。";
    }
}
