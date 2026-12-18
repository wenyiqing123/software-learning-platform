package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.AclSafeRedisContextOffloadStore;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore.OffloadReceipt;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadTools;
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
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 第 3 阶段守卫中间件（order=400）：限制工具输出最大字符数并支持三层冷外存无损卸载（Artifact Offload）。
 */
public final class ToolOutputBoundMiddleware implements MiddlewareBase {
    private static final String TRUNCATION_MARKER = "\n...[工具输出较长，已截断保留首尾摘要]...\n";
    private final int maxChars;
    private final ContextOffloadStore offloadStore;
    private final AgentScopeProperties.Runtime runtimeProps;
    private final AgentObservabilityStore observabilityStore;

    public ToolOutputBoundMiddleware(int maxChars) {
        this(maxChars, null, null, null);
    }

    public ToolOutputBoundMiddleware(
            int maxChars,
            ContextOffloadStore offloadStore,
            AgentScopeProperties.Runtime runtimeProps,
            AgentObservabilityStore observabilityStore
    ) {
        this.maxChars = Math.max(200, maxChars);
        this.offloadStore = offloadStore;
        this.runtimeProps = runtimeProps;
        this.observabilityStore = observabilityStore;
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
        StudentRequestContext reqCtx = StudentRequestContext.from(ctx);
        List<Msg> messages = input.messages();
        boolean messagesModified = false;
        List<Msg> boundedMessages = messages;
        if (messages != null && !messages.isEmpty()) {
            boundedMessages = new ArrayList<>(messages.size());
            for (Msg msg : messages) {
                if (msg != null && msg.getRole() == MsgRole.TOOL) {
                    Msg trimmed = boundToolMessage(msg, reqCtx);
                    if (trimmed != msg) {
                        messagesModified = true;
                    }
                    boundedMessages.add(trimmed);
                } else {
                    boundedMessages.add(msg);
                }
            }
        }

        List<ToolSchema> effectiveTools = input.tools();
        boolean toolsModified = false;
        if (effectiveTools != null && !effectiveTools.isEmpty()
                && (reqCtx == null || reqCtx.offloadedArtifactIds().isEmpty())) {
            List<ToolSchema> filtered = effectiveTools.stream()
                    .filter(ts -> ts == null || !ContextOffloadTools.TOOL_READ_OFFLOADED.equals(ts.getName()))
                    .toList();
            if (filtered.size() != effectiveTools.size()) {
                effectiveTools = filtered;
                toolsModified = true;
            }
        }

        if (!messagesModified && !toolsModified) {
            return next.apply(input);
        }
        return next.apply(new ReasoningInput(boundedMessages, effectiveTools, input.options()));
    }

    private Msg boundToolMessage(Msg msg, StudentRequestContext reqCtx) {
        int threshold = resolveOffloadThreshold();
        boolean canOffload = reqCtx != null
                && offloadStore != null
                && (runtimeProps == null || runtimeProps.isOffloadEnabled());

        List<ContentBlock> blocks = msg.getContent();
        boolean changed = false;
        List<ToolResultBlock> rebuilt = new ArrayList<>(blocks.size());
        for (ContentBlock block : blocks) {
            if (block instanceof ToolResultBlock result) {
                boolean isReadOffloadSelf = ContextOffloadTools.TOOL_READ_OFFLOADED.equals(result.getName());
                List<ContentBlock> outputs = new ArrayList<>(result.getOutput().size());
                boolean resultChanged = false;
                for (ContentBlock outBlock : result.getOutput()) {
                    if (outBlock instanceof TextBlock tb && tb.getText() != null) {
                        String rawText = tb.getText();
                        if (canOffload && !isReadOffloadSelf && rawText.length() > threshold) {
                            OffloadReceipt receipt = offloadOrReuse(result.getId(), result.getName(), rawText, reqCtx);
                            outputs.add(TextBlock.builder().text(formatOffloadSummary(receipt)).build());
                            resultChanged = true;
                        } else if (rawText.length() > maxChars) {
                            outputs.add(TextBlock.builder().text(boundText(rawText, maxChars)).build());
                            resultChanged = true;
                        } else {
                            outputs.add(outBlock);
                        }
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

    private int resolveOffloadThreshold() {
        if (runtimeProps != null && runtimeProps.isOffloadEnabled()) {
            return Math.max(200, runtimeProps.getOffloadThresholdChars());
        }
        return maxChars;
    }

    private OffloadReceipt offloadOrReuse(
            String callId,
            String toolName,
            String rawText,
            StudentRequestContext reqCtx
    ) {
        if (callId != null && !callId.isBlank()) {
            OffloadReceipt existing = reqCtx.getOffloadReceiptByCallId(callId);
            if (existing != null) {
                return existing;
            }
        }
        String ownerUser = AclSafeRedisContextOffloadStore.resolveOwnerUserId(reqCtx);
        String ownerSession = AclSafeRedisContextOffloadStore.resolveOwnerSessionId(reqCtx);
        OffloadReceipt receipt = offloadStore.offload(ownerUser, ownerSession, toolName, rawText);
        reqCtx.recordOffloadReceipt(callId, receipt);
        if (observabilityStore != null) {
            observabilityStore.recordOffloadWrite(receipt.storedChars());
        }
        return receipt;
    }

    private static String formatOffloadSummary(OffloadReceipt receipt) {
        return "[冷外存卸载通知] 工具「" + receipt.toolName() + "」原始输出共 " + receipt.originalChars()
                + " 字符，已无损卸载至隔离冷外存。\n"
                + "- artifact_id: " + receipt.artifactId() + "\n"
                + "- 若需查阅未展示段落，请调用 " + ContextOffloadTools.TOOL_READ_OFFLOADED
                + "(artifact_id=\"" + receipt.artifactId() + "\", offset=0, limit=1800) 分段按需读取。\n"
                + "【首尾摘要】\n" + receipt.previewText();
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
