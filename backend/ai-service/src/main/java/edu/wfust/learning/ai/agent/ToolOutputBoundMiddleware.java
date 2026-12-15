package edu.wfust.learning.ai.agent;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 第 3 阶段守卫中间件（order=400）：限制工具输出最大字符数，防止长学情列表撑爆推理上下文。
 */
public final class ToolOutputBoundMiddleware implements MiddlewareBase {
    private static final String TRUNCATION_MARKER = "\n...[工具输出较长，已截断保留首尾摘要]...\n";
    private final int maxChars;

    public ToolOutputBoundMiddleware(int maxChars) {
        this.maxChars = Math.max(200, maxChars);
    }

    @Override
    public int order() {
        return 400;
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
                String bounded = boundText(delta.getDelta(), maxChars);
                if (!bounded.equals(delta.getDelta())) {
                    return new ToolResultTextDeltaEvent(
                            delta.getId(),
                            delta.getCreatedAt(),
                            delta.getReplyId(),
                            delta.getToolCallId(),
                            delta.getToolCallName(),
                            bounded,
                            delta.getMetadata()
                    );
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
        List<Msg> boundedMessages = new ArrayList<>(messages.size());
        for (Msg msg : messages) {
            if (msg != null && msg.getRole() == MsgRole.TOOL) {
                Msg trimmed = boundToolMessage(msg);
                if (trimmed != msg) {
                    modified = true;
                }
                boundedMessages.add(trimmed);
            } else {
                boundedMessages.add(msg);
            }
        }
        if (!modified) {
            return next.apply(input);
        }
        return next.apply(new ReasoningInput(boundedMessages, input.tools(), input.options()));
    }

    private Msg boundToolMessage(Msg msg) {
        List<ContentBlock> blocks = msg.getContent();
        boolean changed = false;
        List<ToolResultBlock> rebuilt = new ArrayList<>(blocks.size());
        for (ContentBlock block : blocks) {
            if (block instanceof ToolResultBlock result) {
                List<ContentBlock> outputs = new ArrayList<>(result.getOutput().size());
                boolean resultChanged = false;
                for (ContentBlock outBlock : result.getOutput()) {
                    if (outBlock instanceof TextBlock tb && tb.getText() != null && tb.getText().length() > maxChars) {
                        outputs.add(TextBlock.builder().text(boundText(tb.getText(), maxChars)).build());
                        resultChanged = true;
                    } else {
                        outputs.add(outBlock);
                    }
                }
                if (resultChanged) {
                    changed = true;
                    rebuilt.add(new ToolResultBlock(result.getId(), result.getName(), outputs,
                            result.getMetadata(), result.getState()));
                } else {
                    rebuilt.add(result);
                }
            }
        }
        if (!changed) {
            return msg;
        }
        return new ToolResultMessage(rebuilt);
    }

    static String boundText(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) {
            return text == null ? "" : text;
        }
        int head = (int) Math.floor(maxChars * 0.65);
        int tail = Math.max(60, maxChars - head);
        return text.substring(0, head).stripTrailing()
                + TRUNCATION_MARKER
                + text.substring(text.length() - tail).stripLeading();
    }
}
