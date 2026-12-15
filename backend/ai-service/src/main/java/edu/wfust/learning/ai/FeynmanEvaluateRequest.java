package edu.wfust.learning.ai;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.regex.Pattern;

public record FeynmanEvaluateRequest(
        @NotBlank(message = "知识点不能为空")
        @Size(max = 100, message = "知识点名称不能超过 100 个字符")
        String knowledgePoint,
        @NotBlank(message = "学生讲解内容不能为空")
        @Size(min = 10, max = 2000, message = "讲解内容长度需在 10 到 2000 个字符之间")
        String studentExplanation,
        Long courseId,
        @Size(max = 64, message = "会话标识不能超过 64 个字符")
        String sessionId,
        Boolean resetSession
) {
    private static final Pattern SESSION_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    public FeynmanEvaluateRequest(String knowledgePoint, String studentExplanation, Long courseId) {
        this(knowledgePoint, studentExplanation, courseId, null, null);
    }

    @AssertTrue(message = "讲解内容有效字符不能少于 10 个")
    public boolean isValidTrimmedExplanation() {
        return studentExplanation == null || studentExplanation.trim().length() >= 10;
    }

    @AssertTrue(message = "sessionId 格式不合法")
    public boolean isValidSessionId() {
        return sessionId == null || sessionId.isBlank() || SESSION_ID_PATTERN.matcher(sessionId.trim()).matches();
    }
}
