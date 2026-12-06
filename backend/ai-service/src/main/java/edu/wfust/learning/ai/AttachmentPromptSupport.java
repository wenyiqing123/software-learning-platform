package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.ErrorCodes;
import org.springframework.ai.content.Media;
import org.springframework.http.HttpStatus;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** 构建多模态附件问答的受控提示词，并解码内联图片 Media 给本地模型客户端。 */
final class AttachmentPromptSupport {
    private static final int MAX_TEXT_ONLY_CHARS = 5_000;
    private static final int MAX_WITH_IMAGES_CHARS = 3_800;
    private static final int MIN_PER_ATTACHMENT_CHARS = 600;
    private static final int MAX_IMAGES_PER_PROMPT = 4;
    private static final String EXCERPT_GAP_MARKER = "\n...[正文较长，已精简中间部分并保留首尾关键内容]...\n";

    private AttachmentPromptSupport() {
    }

    static String buildPrompt(AnswerRequest request, PythonKnowledgeResponse knowledge) {
        StringBuilder builder = new StringBuilder();
        builder.append("你是高校软件工程与计算机课程 AI 学习助教。")
                .append("请严格依据用户上传的文件和图片内容回答问题，给出条理清晰、适合朗读的中文解析与要点总结；")
                .append("不要编造附件或图片中不存在的内容，如信息不足请如实说明。\n\n")
                .append("用户提问：").append(request.effectiveQuestion()).append("\n");

        List<AnswerRequest.AttachmentInput> attachments = request.attachments();
        boolean hasAnyImage = attachments.stream().anyMatch(AnswerRequest.AttachmentInput::hasImage);
        long textCarrierCount = Math.max(1L, attachments.stream().filter(AnswerRequest.AttachmentInput::hasText).count());
        int totalBudget = hasAnyImage ? MAX_WITH_IMAGES_CHARS : MAX_TEXT_ONLY_CHARS;
        int fairShare = Math.max(MIN_PER_ATTACHMENT_CHARS, (int) (totalBudget / textCarrierCount));
        int remainingBudget = totalBudget;

        for (int index = 0; index < attachments.size(); index++) {
            AnswerRequest.AttachmentInput item = attachments.get(index);
            String label = item.category() == null || item.category().isBlank() ? "file" : item.category();
            builder.append("\n[附件 ").append(index + 1).append("] ")
                    .append(item.name()).append(" (").append(label).append(")\n");
            if (item.hasImage()) {
                builder.append("（已附带原始图像输入，请直接识图理解画面信息）\n");
            }
            if (item.hasText()) {
                String prefix = item.hasImage() ? "OCR 识别文字：\n" : "文件内容：\n";
                builder.append(prefix);
                String text = item.extractedText().trim();
                if (remainingBudget <= 0) {
                    builder.append("...[其余附件正文超出上下文预算已省略]\n");
                } else {
                    int allowed = (index == attachments.size() - 1)
                            ? remainingBudget
                            : Math.min(remainingBudget, Math.max(fairShare, MIN_PER_ATTACHMENT_CHARS));
                    String bounded = excerptText(text, allowed);
                    builder.append(bounded).append('\n');
                    remainingBudget = Math.max(0, remainingBudget - Math.min(text.length(), allowed));
                }
            } else if (!item.hasImage()) {
                builder.append("（该附件暂无可提取文本）\n");
            }
        }

        if (!request.question().isBlank()
                && knowledge != null
                && knowledge.hasEvidence()
                && knowledge.triples() != null
                && !knowledge.triples().isEmpty()) {
            builder.append("\n[课程知识图谱辅助参考（仅在直接相关时引用）]\n");
            for (PythonTriple triple : knowledge.triples().stream().limit(3).toList()) {
                builder.append("- ")
                        .append(triple.subject()).append(" -> ")
                        .append(triple.predicate()).append(" -> ")
                        .append(triple.object()).append('\n');
            }
        }
        return builder.toString().trim();
    }

    static String excerptText(String text, int maxChars) {
        if (text.length() <= maxChars || maxChars < 120) {
            return text.length() <= maxChars ? text : text.substring(0, Math.max(1, maxChars));
        }
        int headChars = (int) Math.floor(maxChars * 0.65);
        int tailChars = Math.max(80, maxChars - headChars);
        return text.substring(0, headChars).stripTrailing()
                + EXCERPT_GAP_MARKER
                + text.substring(text.length() - tailChars).stripLeading();
    }

    static List<Media> extractMedia(AnswerRequest request) {
        if (request == null || !request.hasAttachments()) {
            return List.of();
        }
        List<Media> mediaList = new ArrayList<>();
        for (AnswerRequest.AttachmentInput item : request.attachments()) {
            if (!item.hasImage()) {
                continue;
            }
            if (mediaList.size() >= MAX_IMAGES_PER_PROMPT) {
                throw new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST,
                        "单次最多随问题发送 4 张图片。", true);
            }
            mediaList.add(decodeDataUrl(item.imageDataUrl()));
        }
        return List.copyOf(mediaList);
    }

    private static Media decodeDataUrl(String dataUrl) {
        int comma = dataUrl.indexOf(',');
        if (comma <= 5 || comma >= dataUrl.length() - 1) {
            throw invalidImage();
        }
        String header = dataUrl.substring(5, comma);
        int semi = header.indexOf(';');
        String mimeRaw = (semi > 0 ? header.substring(0, semi) : header).trim();
        if (!mimeRaw.startsWith("image/") || !header.toLowerCase().contains(";base64")) {
            throw invalidImage();
        }
        try {
            MimeType mimeType = MimeTypeUtils.parseMimeType(mimeRaw);
            byte[] bytes = Base64.getDecoder().decode(dataUrl.substring(comma + 1).trim());
            if (bytes.length == 0) {
                throw invalidImage();
            }
            return Media.builder().mimeType(mimeType).data(bytes).build();
        } catch (IllegalArgumentException ex) {
            throw invalidImage();
        }
    }

    private static AiFailure invalidImage() {
        return new AiFailure(HttpStatus.BAD_REQUEST, ErrorCodes.INVALID_AI_REQUEST, "上传的图片数据格式无效。", true);
    }
}
