package edu.wfust.learning.ai;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public record AnswerRequest(@Size(max = 2000) String question, QaMode mode,
                            @Size(max = 10) List<@NotBlank @Size(max = 2000) String> historyMessages,
                            @Size(max = 20) List<@NotBlank @Size(max = 200) String> historyEntities,
                            @Size(max = 10) List<@NotBlank @Size(max = 200) String> entities,
                            @Size(max = 5) List<@Valid AttachmentInput> attachments,
                            @Size(max = 64) String sessionId,
                            Boolean socraticMode) {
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

    public AnswerRequest {
        question = question == null ? "" : question;
        if (mode == null) mode = QaMode.RANKED;
        historyMessages = historyMessages == null ? List.of() : List.copyOf(historyMessages);
        historyEntities = historyEntities == null ? List.of() : List.copyOf(historyEntities);
        entities = entities == null ? List.of() : List.copyOf(entities);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
        sessionId = sessionId == null || sessionId.isBlank() ? null : sessionId.trim();
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities,
                         List<AttachmentInput> attachments) {
        this(question, mode, historyMessages, historyEntities, entities, attachments, null, null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages,
                         List<String> historyEntities, List<String> entities) {
        this(question, mode, historyMessages, historyEntities, entities, List.of(), null, null);
    }

    public AnswerRequest(String question, QaMode mode) {
        this(question, mode, List.of(), List.of(), List.of(), List.of(), null, null);
    }

    public AnswerRequest(String question, QaMode mode, List<String> historyMessages, List<String> historyEntities) {
        this(question, mode, historyMessages, historyEntities, List.of(), List.of(), null, null);
    }

    @AssertTrue(message = "问题不能为空")
    public boolean isQuestionOrAttachmentsPresent() {
        return !question.isBlank() || !attachments.isEmpty();
    }

    public boolean hasAttachments() {
        return !attachments.isEmpty();
    }

    public String effectiveQuestion() {
        return question.isBlank() ? "请结合我上传的文件和图片内容，进行清晰详细的解析并总结核心要点。" : question;
    }
}
