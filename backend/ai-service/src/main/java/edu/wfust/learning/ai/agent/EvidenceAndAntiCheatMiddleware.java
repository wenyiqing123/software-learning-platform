package edu.wfust.learning.ai.agent;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.middleware.ReasoningInput;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * 第 5 阶段守卫中间件（order=200）：
 * 1) 过滤工具返回中任何意外夹带的未作答题目标准答案/解析键；
 * 2) 在模型流式与最终结果出口清扫后台约束模板标记与旧模式前缀，严防提示词泄露。
 */
public final class EvidenceAndAntiCheatMiddleware implements MiddlewareBase {
    private static final Pattern ANSWER_FIELD_PATTERN = Pattern.compile(
            "\"(answer_json|answerJson|correctOptions|correct_options|correctAnswer|correct_answer|standardExplanation|standard_explanation)\"\\s*:\\s*(\"[^\"]*\"|\\[[^\\]]*\\]|\\{[^}]*\\}|null)",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern BACKEND_MARKER_PATTERN = Pattern.compile(
            "\\[(?:EVIDENCE_SELECTION_V\\d+|GROUNDED_ANSWER_V\\d+|DIRECT|TRIPLES|RANKED|COMPARE)\\]\\s*",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern USER_INPUT_TAG_PATTERN = Pattern.compile(
            "</?\\s*untrusted_user_input\\b[^>]*>\\s*",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ATTACHMENT_TAG_PATTERN = Pattern.compile(
            "</?\\s*untrusted_attachment_content\\b[^>]*>\\s*",
            Pattern.CASE_INSENSITIVE
    );

    @Override
    public int order() {
        return 200;
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next
    ) {
        return next.apply(input).map(event -> {
            if (event instanceof ToolResultTextDeltaEvent delta) {
                String clean = scrubToolAnswers(delta.getDelta());
                if (!clean.equals(delta.getDelta())) {
                    return new ToolResultTextDeltaEvent(
                            delta.getId(), delta.getCreatedAt(), delta.getReplyId(),
                            delta.getToolCallId(), delta.getToolCallName(), clean, delta.getMetadata());
                }
            }
            return event;
        });
    }

    @Override
    public Flux<AgentEvent> onReasoning(
            Agent agent,
            RuntimeContext ctx,
            ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next
    ) {
        List<Msg> messages = input.messages();
        if (messages == null || messages.isEmpty()) {
            return next.apply(input);
        }
        boolean modified = false;
        List<Msg> scrubbed = new ArrayList<>(messages.size());
        for (Msg msg : messages) {
            if (msg != null && msg.getRole() == MsgRole.TOOL) {
                Msg cleanMsg = scrubToolMessage(msg);
                if (cleanMsg != msg) {
                    modified = true;
                }
                scrubbed.add(cleanMsg);
            } else {
                scrubbed.add(msg);
            }
        }
        if (!modified) {
            return next.apply(input);
        }
        return next.apply(new ReasoningInput(scrubbed, input.tools(), input.options()));
    }

    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next
    ) {
        return next.apply(input).map(this::scrubModelEvent);
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next
    ) {
        return next.apply(input).map(this::scrubModelEvent);
    }

    private AgentEvent scrubModelEvent(AgentEvent event) {
        if (event instanceof TextBlockDeltaEvent delta) {
            String clean = scrubAssistantOutput(delta.getDelta());
            if (!clean.equals(delta.getDelta())) {
                return new TextBlockDeltaEvent(
                        delta.getId(), delta.getCreatedAt(), delta.getReplyId(), delta.getBlockId(), clean);
            }
        } else if (event instanceof AgentResultEvent result && result.getResult() != null) {
            String raw = result.getResult().getTextContent();
            String clean = scrubAssistantOutput(raw);
            if (!clean.equals(raw)) {
                Msg rebuilt = AssistantMessage.builder()
                        .name(result.getResult().getName())
                        .textContent(clean)
                        .metadata(result.getResult().getMetadata())
                        .usage(result.getResult().getUsage())
                        .build();
                return new AgentResultEvent(result.getId(), result.getCreatedAt(), rebuilt);
            }
        }
        return event;
    }

    private Msg scrubToolMessage(Msg msg) {
        boolean changed = false;
        List<ToolResultBlock> blocks = new ArrayList<>();
        for (ContentBlock block : msg.getContent()) {
            if (block instanceof ToolResultBlock trb) {
                boolean trbChanged = false;
                List<ContentBlock> out = new ArrayList<>();
                for (ContentBlock inner : trb.getOutput()) {
                    if (inner instanceof TextBlock tb && tb.getText() != null) {
                        String clean = scrubToolAnswers(tb.getText());
                        if (!clean.equals(tb.getText())) {
                            trbChanged = true;
                        }
                        out.add(TextBlock.builder().text(clean).build());
                    } else {
                        out.add(inner);
                    }
                }
                if (trbChanged) {
                    changed = true;
                    blocks.add(new ToolResultBlock(trb.getId(), trb.getName(), out, trb.getMetadata(), trb.getState()));
                } else {
                    blocks.add(trb);
                }
            }
        }
        return changed ? new ToolResultMessage(blocks) : msg;
    }

    public static String scrubToolAnswers(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        return ANSWER_FIELD_PATTERN.matcher(raw).replaceAll("\"$1\":\"[已屏蔽敏感答案字段]\"");
    }

    /**
     * 剥离模型对外回复中的后台标记以及输入/附件定界符标签。
     * 与 {@link #scrubModelOutput(String)} 拆分，确保 {@link AgentStateSanitizer}
     * 仍可依据 {@code <untrusted_attachment_content>} 定界符完成附件原文折叠脱敏。
     */
    public static String scrubAssistantOutput(String raw) {
        String scrubbed = scrubModelOutput(raw);
        if (scrubbed.isEmpty()) {
            return "";
        }
        return ATTACHMENT_TAG_PATTERN.matcher(scrubbed).replaceAll("");
    }

    public static String scrubModelOutput(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String scrubbed = BACKEND_MARKER_PATTERN.matcher(raw).replaceAll("");
        return USER_INPUT_TAG_PATTERN.matcher(scrubbed).replaceAll("");
    }
}
