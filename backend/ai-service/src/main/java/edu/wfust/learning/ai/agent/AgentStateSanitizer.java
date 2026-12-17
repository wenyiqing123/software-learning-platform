package edu.wfust.learning.ai.agent;

import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.util.JsonCodec;
import io.agentscope.core.util.JsonUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 分布式会话状态持久化前的脱敏与容量守卫：
 * 1) 剔除所有 SYSTEM 系统提示词消息与后台提示词标记，严禁任何系统提示词落库；
 * 2) 剥离图片 Base64 二进制并折叠超长不可信附件正文；
 * 3) 在单 Key 字节预算内按完整交互轮次裁剪旧上下文，绝不拆散 tool_use / tool_result 配对。
 */
public final class AgentStateSanitizer {
    private static final int ATTACHMENT_FOLD_THRESHOLD = 300;
    private static final int ATTACHMENT_EXCERPT_KEEP = 180;
    private static final int HISTORIC_TOOL_TEXT_LIMIT = 1400;
    private static final Pattern ATTACHMENT_BLOCK_PATTERN = Pattern.compile(
            "<untrusted_attachment_content([^>]*)>([\\s\\S]*?)</untrusted_attachment_content>",
            Pattern.CASE_INSENSITIVE
    );

    private AgentStateSanitizer() {
    }

    /**
     * 对 AgentState 执行不可变脱敏与单 Key 字节上限裁剪。
     */
    public static AgentState sanitizeState(AgentState state, int maxEntryBytes) {
        if (state == null) {
            return null;
        }
        int byteBudget = Math.max(4096, maxEntryBytes);
        String cleanSummary = sanitizeText(state.getSummary(), true);
        List<Msg> cleanedContext = sanitizeMessages(state.getContext());

        AgentState candidate = rebuildState(state, cleanSummary, cleanedContext);
        JsonCodec codec = JsonUtils.getJsonCodec();
        if (utf8Length(codec.toJson(candidate)) <= byteBudget) {
            return candidate;
        }

        List<Msg> mutable = new ArrayList<>(cleanedContext);
        boolean trimmedAny = false;
        while (mutable.size() > 1 && utf8Length(codec.toJson(candidate)) > byteBudget) {
            int dropEnd = findSafeTurnDropEnd(mutable);
            if (dropEnd <= 0 || dropEnd >= mutable.size()) {
                break;
            }
            mutable.subList(0, dropEnd).clear();
            trimmedAny = true;
            String updatedSummary = appendTrimNotice(cleanSummary, trimmedAny);
            candidate = rebuildState(state, updatedSummary, mutable);
        }

        // 若单轮消息本身极大（例如极大文本），继续从头按文本降级缩短直至符合预算
        if (utf8Length(codec.toJson(candidate)) > byteBudget && !mutable.isEmpty()) {
            List<Msg> compactFallback = new ArrayList<>(mutable.size());
            for (Msg msg : mutable) {
                compactFallback.add(shrinkMessageText(msg, 400));
            }
            String shortSummary = cleanSummary.length() > 600 ? cleanSummary.substring(0, 600) + "..." : cleanSummary;
            candidate = rebuildState(state, appendTrimNotice(shortSummary, true), compactFallback);
            while (compactFallback.size() > 1 && utf8Length(codec.toJson(candidate)) > byteBudget) {
                compactFallback.removeFirst();
                candidate = rebuildState(state, appendTrimNotice(shortSummary, true), compactFallback);
            }
        }
        return candidate;
    }

    public static List<Msg> sanitizeMessages(List<Msg> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        List<Msg> sanitized = new ArrayList<>(messages.size());
        for (Msg msg : messages) {
            if (msg == null || msg.getRole() == MsgRole.SYSTEM) {
                continue;
            }
            Msg clean = sanitizeSingleMessage(msg);
            if (clean != null) {
                sanitized.add(clean);
            }
        }
        return List.copyOf(sanitized);
    }

    private static Msg sanitizeSingleMessage(Msg msg) {
        List<ContentBlock> blocks = msg.getContent();
        if (blocks == null || blocks.isEmpty()) {
            return msg;
        }
        List<ContentBlock> cleanBlocks = new ArrayList<>(blocks.size());
        for (ContentBlock block : blocks) {
            if (block instanceof ImageBlock) {
                cleanBlocks.add(TextBlock.builder().text("[已省略历史图片附件二进制数据]").build());
            } else if (block instanceof TextBlock tb) {
                String clean = sanitizeText(tb.getText(), msg.getRole() == MsgRole.ASSISTANT);
                if (msg.getRole() == MsgRole.USER) {
                    clean = foldLongAttachmentBlocks(clean);
                }
                cleanBlocks.add(TextBlock.builder().text(clean).build());
            } else if (block instanceof ThinkingBlock thinking) {
                String clean = sanitizeText(thinking.getThinking(), true);
                if (!clean.isBlank()) {
                    cleanBlocks.add(ThinkingBlock.builder()
                            .thinking(clean.length() > 360 ? clean.substring(0, 360) + "..." : clean)
                            .build());
                }
            } else if (block instanceof ToolResultBlock trb) {
                cleanBlocks.add(sanitizeToolResultBlock(trb));
            } else {
                cleanBlocks.add(block);
            }
        }
        return rebuildMessage(msg, cleanBlocks);
    }

    private static ToolResultBlock sanitizeToolResultBlock(ToolResultBlock trb) {
        List<ContentBlock> rawOut = trb.getOutput();
        if (rawOut == null || rawOut.isEmpty()) {
            return trb;
        }
        List<ContentBlock> cleanOut = new ArrayList<>(rawOut.size());
        for (ContentBlock item : rawOut) {
            if (item instanceof ImageBlock) {
                cleanOut.add(TextBlock.builder().text("[已省略工具图片载荷]").build());
            } else if (item instanceof TextBlock tb) {
                String clean = sanitizeText(tb.getText(), true);
                if (clean.length() > HISTORIC_TOOL_TEXT_LIMIT) {
                    clean = clean.substring(0, HISTORIC_TOOL_TEXT_LIMIT) + "\n...[历史工具输出已按预算折叠]";
                }
                cleanOut.add(TextBlock.builder().text(clean).build());
            } else {
                cleanOut.add(item);
            }
        }
        return new ToolResultBlock(trb.getId(), trb.getName(), cleanOut, trb.getMetadata(), trb.getState());
    }

    private static Msg shrinkMessageText(Msg msg, int limit) {
        List<ContentBlock> blocks = msg.getContent();
        if (blocks == null || blocks.isEmpty()) {
            return msg;
        }
        List<ContentBlock> shrunk = new ArrayList<>(blocks.size());
        for (ContentBlock block : blocks) {
            if (block instanceof TextBlock tb && tb.getText() != null && tb.getText().length() > limit) {
                shrunk.add(TextBlock.builder().text(tb.getText().substring(0, limit) + "...").build());
            } else if (block instanceof ToolResultBlock trb) {
                List<ContentBlock> shortOut = new ArrayList<>();
                for (ContentBlock inner : trb.getOutput()) {
                    if (inner instanceof TextBlock tb && tb.getText() != null && tb.getText().length() > limit) {
                        shortOut.add(TextBlock.builder().text(tb.getText().substring(0, limit) + "...").build());
                    } else {
                        shortOut.add(inner);
                    }
                }
                shrunk.add(new ToolResultBlock(trb.getId(), trb.getName(), shortOut, trb.getMetadata(), trb.getState()));
            } else {
                shrunk.add(block);
            }
        }
        return rebuildMessage(msg, shrunk);
    }

    private static Msg rebuildMessage(Msg origin, List<ContentBlock> blocks) {
        if (origin instanceof UserMessage) {
            return UserMessage.builder()
                    .id(origin.getId())
                    .name(origin.getName())
                    .content(blocks)
                    .metadata(origin.getMetadata())
                    .timestamp(origin.getTimestamp())
                    .usage(origin.getUsage())
                    .build();
        }
        if (origin instanceof AssistantMessage) {
            return AssistantMessage.builder()
                    .id(origin.getId())
                    .name(origin.getName())
                    .content(blocks)
                    .metadata(origin.getMetadata())
                    .timestamp(origin.getTimestamp())
                    .usage(origin.getUsage())
                    .build();
        }
        if (origin instanceof ToolResultMessage) {
            List<ToolResultBlock> trbs = new ArrayList<>(blocks.size());
            for (ContentBlock b : blocks) {
                if (b instanceof ToolResultBlock trb) {
                    trbs.add(trb);
                }
            }
            return ToolResultMessage.builder()
                    .id(origin.getId())
                    .name(origin.getName())
                    .results(trbs)
                    .metadata(origin.getMetadata())
                    .timestamp(origin.getTimestamp())
                    .usage(origin.getUsage())
                    .build();
        }
        return Msg.builder()
                .id(origin.getId())
                .name(origin.getName())
                .role(origin.getRole())
                .content(blocks)
                .metadata(origin.getMetadata())
                .timestamp(origin.getTimestamp())
                .usage(origin.getUsage())
                .build();
    }

    private static AgentState rebuildState(AgentState origin, String summary, List<Msg> context) {
        return AgentState.builder()
                .sessionId(origin.getSessionId())
                .userId(origin.getUserId())
                .summary(summary)
                .context(context)
                .replyId(origin.getReplyId())
                .curIter(origin.getCurIter())
                .shutdownInterrupted(origin.isShutdownInterrupted())
                .permissionContext(origin.getPermissionContext())
                .toolContext(origin.getToolContext())
                .tasksContext(origin.getTasksContext())
                .planModeContext(origin.getPlanModeContext())
                .build();
    }

    /**
     * 找到下一个安全整轮边界（优先在第二条 USER 消息处切断；否则保证跳过成对的 ASSISTANT(tool_use)+TOOL）。
     */
    private static int findSafeTurnDropEnd(List<Msg> msgs) {
        if (msgs.size() <= 1) {
            return 0;
        }
        for (int i = 1; i < msgs.size(); i++) {
            if (msgs.get(i).getRole() == MsgRole.USER) {
                return i;
            }
        }
        int idx = 1;
        while (idx < msgs.size() && msgs.get(idx).getRole() == MsgRole.TOOL) {
            idx++;
        }
        if (idx < msgs.size() && hasToolUse(msgs.get(idx - 1))) {
            while (idx < msgs.size() && msgs.get(idx).getRole() == MsgRole.TOOL) {
                idx++;
            }
        }
        return idx < msgs.size() ? idx : 1;
    }

    static boolean hasToolUse(Msg msg) {
        if (msg == null || msg.getRole() != MsgRole.ASSISTANT || msg.getContent() == null) {
            return false;
        }
        return msg.getContent().stream().anyMatch(ToolUseBlock.class::isInstance);
    }

    static String foldLongAttachmentBlocks(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        Matcher matcher = ATTACHMENT_BLOCK_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder(text.length());
        while (matcher.find()) {
            String attrs = matcher.group(1) == null ? "" : matcher.group(1);
            String body = matcher.group(2) == null ? "" : matcher.group(2).trim();
            if (attrs.toLowerCase(java.util.Locale.ROOT).contains("source=\"local_workspace\"")) {
                String label = extractFilenameAttr(attrs);
                String desc = label.isEmpty() ? "" : "（" + label + "）";
                String replacement = "<untrusted_attachment_content" + attrs + ">\n"
                        + "[已省略历史本机文件上下文" + desc + "（共 " + body.length() + " 字，本机全文不落持久化存储）]\n"
                        + "</untrusted_attachment_content>";
                matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
                continue;
            }
            if (body.length() <= ATTACHMENT_FOLD_THRESHOLD) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                String head = body.substring(0, Math.min(ATTACHMENT_EXCERPT_KEEP, body.length())).stripTrailing();
                String replacement = "<untrusted_attachment_content" + attrs + ">\n"
                        + head + "\n...[历史附件正文共 " + body.length() + " 字，持久化已折叠]\n</untrusted_attachment_content>";
                matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String extractFilenameAttr(String attrs) {
        if (attrs == null || attrs.isBlank()) {
            return "";
        }
        Matcher m = Pattern.compile("filename=\"([^\"]{1,120})\"").matcher(attrs);
        return m.find() ? sanitizeText(m.group(1), false).trim() : "";
    }

    private static String sanitizeText(String raw, boolean scrubAnswers) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String clean = EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw);
        if (scrubAnswers) {
            clean = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(clean);
        }
        return clean;
    }

    private static String appendTrimNotice(String summary, boolean trimmed) {
        String base = summary == null ? "" : summary.trim();
        String notice = "早期超限对话消息已按预算归档裁剪";
        if (!trimmed || base.contains(notice)) {
            return base;
        }
        return base.isEmpty() ? notice : base + "\n" + notice;
    }

    private static int utf8Length(String json) {
        return json == null ? 0 : json.getBytes(StandardCharsets.UTF_8).length;
    }
}
