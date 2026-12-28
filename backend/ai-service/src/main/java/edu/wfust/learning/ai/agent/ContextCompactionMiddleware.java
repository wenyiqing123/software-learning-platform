package edu.wfust.learning.ai.agent;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;

/**
 * 上下文自动压缩中间件（order=380）：
 * 1) 当非系统消息条数或字符规模超过阈值时，安全截断较早对话轮次并更新 AgentState.summary；
 * 2) 严格保证 ASSISTANT(tool_use) 与其后 TOOL(tool_result) 配对不被拆散；
 * 3) 仅向单次 ReasoningInput 临时注入前序滚动摘要消息，不反向写入 AgentState 避免重复叠加。
 */
public final class ContextCompactionMiddleware implements MiddlewareBase {
    private static final Logger log = LoggerFactory.getLogger(ContextCompactionMiddleware.class);
    private static final String SUMMARY_HEADER = "【前序多轮对话压缩摘要】";
    private static final String SUMMARY_DISCLAIMER = "（历史对话回顾，非权威课程证据，结论以图谱/教材为准）";
    private static final Pattern UNTRUSTED_USER_TAG_PATTERN =
            Pattern.compile("</?\\s*untrusted_user_input[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTACHMENT_CONTENT_PATTERN =
            Pattern.compile("<untrusted_attachment_content[^>]*>[\\s\\S]*?</untrusted_attachment_content>", Pattern.CASE_INSENSITIVE);

    private final boolean enabled;
    private final int maxMessages;
    private final int maxChars;
    private final int keepRecentMessages;
    private final int maxSummaryChars;
    private final double lowWatermarkRatio;
    private final boolean asyncLlmSummaryEnabled;
    private final int llmSummaryMaxTokens;
    private final long llmSummaryTimeoutMs;
    private final AgentObservabilityStore observabilityStore;
    private final ContextSummaryRefiner summaryRefiner;
    private final AgentStateStore stateStore;

    public ContextCompactionMiddleware() {
        this(new AgentScopeProperties.Compaction(), null, null, null);
    }

    public ContextCompactionMiddleware(AgentScopeProperties.Compaction config) {
        this(config, null, null, null);
    }

    public ContextCompactionMiddleware(
            AgentScopeProperties.Compaction config,
            AgentObservabilityStore observabilityStore,
            ContextSummaryRefiner summaryRefiner,
            AgentStateStore stateStore
    ) {
        AgentScopeProperties.Compaction cfg = config == null ? new AgentScopeProperties.Compaction() : config;
        this.enabled = cfg.isEnabled();
        this.maxMessages = Math.max(4, cfg.getMaxMessages());
        this.maxChars = Math.max(2000, cfg.getMaxChars());
        this.keepRecentMessages = Math.max(2, Math.min(cfg.getKeepRecentMessages(), this.maxMessages - 1));
        this.maxSummaryChars = Math.max(400, cfg.getMaxSummaryChars());
        this.lowWatermarkRatio = cfg.getLowWatermarkRatio();
        this.asyncLlmSummaryEnabled = cfg.isAsyncLlmSummaryEnabled();
        this.llmSummaryMaxTokens = cfg.getLlmSummaryMaxTokens();
        this.llmSummaryTimeoutMs = cfg.getLlmSummaryTimeoutMs();
        this.observabilityStore = observabilityStore;
        this.summaryRefiner = summaryRefiner;
        this.stateStore = stateStore;
    }

    @Override
    public int order() {
        return 380;
    }

    @Override
    public Flux<AgentEvent> onReasoning(
            Agent agent,
            RuntimeContext ctx,
            ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next
    ) {
        if (!enabled || input == null || input.messages() == null || input.messages().isEmpty()) {
            return next.apply(input);
        }
        try {
            ReasoningInput compacted = compactIfNeeded(ctx, input);
            return next.apply(compacted);
        } catch (RuntimeException ex) {
            log.warn("Context compaction failed gracefully, forwarding original reasoning input: {}", ex.getMessage());
            return next.apply(input);
        }
    }

    private ReasoningInput compactIfNeeded(RuntimeContext ctx, ReasoningInput input) {
        List<Msg> incoming = input.messages();
        List<Msg> systemMessages = new ArrayList<>(1);
        List<Msg> conversation = new ArrayList<>(incoming.size());
        for (Msg msg : incoming) {
            if (msg == null) {
                continue;
            }
            if (msg.getRole() == MsgRole.SYSTEM) {
                systemMessages.add(msg);
            } else {
                conversation.add(msg);
            }
        }
        if (conversation.isEmpty()) {
            return input;
        }

        // 若已存在注入过的摘要消息，先剥离避免重复估算与叠加
        String existingInjectedSummary = "";
        if (!conversation.isEmpty() && isSummaryInjectionMessage(conversation.getFirst())) {
            existingInjectedSummary = extractSummaryBody(conversation.removeFirst());
        }

        AgentState state = ctx != null ? ctx.getAgentState() : null;
        StudentRequestContext reqCtx = ctx != null ? ctx.get(StudentRequestContext.class) : null;
        String storedSummary = state != null ? safeString(state.getSummary()) : existingInjectedSummary;
        int totalChars = estimateChars(conversation);
        boolean exceedsThreshold = conversation.size() > maxMessages || totalChars > maxChars;
        int targetKeepMessages = Math.max(2, Math.min(keepRecentMessages, (int) Math.floor(maxMessages * lowWatermarkRatio)));
        int targetChars = Math.max(800, (int) Math.floor(maxChars * lowWatermarkRatio));

        List<Msg> retained = conversation;
        String effectiveSummary = storedSummary;
        boolean modified = false;
        String droppedTranscriptForAsync = "";
        int droppedCount = 0;

        if (exceedsThreshold && conversation.size() > targetKeepMessages) {
            int splitIdx = findSafeTailStartWithHysteresis(conversation, targetKeepMessages, targetChars);
            if (splitIdx > 0 && splitIdx < conversation.size()) {
                List<Msg> dropped = conversation.subList(0, splitIdx);
                droppedCount = dropped.size();
                retained = new ArrayList<>(conversation.subList(splitIdx, conversation.size()));
                String droppedDigest = buildDeterministicDigest(dropped);
                droppedTranscriptForAsync = buildDroppedTranscript(dropped);
                effectiveSummary = mergeSummary(storedSummary, droppedDigest);
                effectiveSummary = appendAnchorSlots(effectiveSummary, reqCtx);
                modified = true;

                if (state != null) {
                    state.setSummary(effectiveSummary);
                    List<Msg> cleanTail = new ArrayList<>(retained.size());
                    for (Msg m : retained) {
                        if (!isSummaryInjectionMessage(m)) {
                            cleanTail.add(m);
                        }
                    }
                    state.contextMutable().clear();
                    state.contextMutable().addAll(cleanTail);
                }
            }
        }

        if (!modified && reqCtx != null && !effectiveSummary.isBlank()) {
            effectiveSummary = appendAnchorSlots(effectiveSummary, reqCtx);
        }

        if (modified) {
            int charsAfter = estimateChars(retained) + effectiveSummary.length();
            if (observabilityStore != null) {
                observabilityStore.recordCompactionTriggered(droppedCount, totalChars, charsAfter);
            }
            scheduleAsyncSemanticRefinement(reqCtx, state, effectiveSummary, droppedTranscriptForAsync);
        }

        if (!modified && effectiveSummary.isBlank()) {
            return input;
        }

        List<Msg> outbound = new ArrayList<>(systemMessages.size() + 1 + retained.size());
        outbound.addAll(systemMessages);
        if (!effectiveSummary.isBlank()) {
            outbound.add(new UserMessage(List.of(
                    TextBlock.builder().text(SUMMARY_HEADER + "\n" + ensureDisclaimer(effectiveSummary)).build()
            )));
        }
        outbound.addAll(retained);
        return new ReasoningInput(outbound, input.tools(), input.options());
    }

    private String appendAnchorSlots(String summary, StudentRequestContext reqCtx) {
        if (reqCtx == null) {
            return ensureDisclaimer(summary);
        }
        String result = ensureDisclaimer(summary);
        if (reqCtx.entities() != null && !reqCtx.entities().isEmpty()) {
            List<String> entityNames = reqCtx.entities().stream()
                    .filter(e -> e != null)
                    .map(e -> (e.canonicalName() != null && !e.canonicalName().isBlank())
                            ? e.canonicalName().trim()
                            : safeString(e.rawText()).trim())
                    .filter(name -> !name.isEmpty())
                    .distinct()
                    .limit(6)
                    .toList();
            if (!entityNames.isEmpty()) {
                result = mergeSummary(result, "涉及知识点：" + String.join("、", entityNames));
            }
        }
        var planSnapshot = reqCtx.hasExecutionPlan() ? reqCtx.snapshotExecutionPlan() : null;
        if (planSnapshot != null && planSnapshot.goal() != null && !planSnapshot.goal().isBlank()) {
            result = mergeSummary(result, "当前学习目标：" + truncate(planSnapshot.goal(), 80));
        }
        if (!reqCtx.workspaceFileSummaries().isEmpty()) {
            String wsDigest = "当前会话工作区已有文件：" + String.join("、", reqCtx.workspaceFileSummaries());
            result = mergeSummary(result, wsDigest);
        }
        if (!reqCtx.offloadedArtifactIds().isEmpty()) {
            String offloadDigest = "本会话冷外存可用工件 ID（按需调用 read_offloaded_context 读取）："
                    + String.join("、", reqCtx.offloadedArtifactIds());
            result = mergeSummary(result, offloadDigest);
        }
        return result;
    }

    private void scheduleAsyncSemanticRefinement(
            StudentRequestContext reqCtx,
            AgentState state,
            String effectiveSummary,
            String droppedTranscript
    ) {
        if (!asyncLlmSummaryEnabled || summaryRefiner == null || stateStore == null
                || reqCtx == null || state == null || droppedTranscript == null || droppedTranscript.isBlank()) {
            return;
        }
        String userId = reqCtx.userId();
        String rawSession = reqCtx.rawSessionId();
        if (userId == null || userId.isBlank() || "anonymous".equalsIgnoreCase(userId.trim())
                || rawSession == null || rawSession.isBlank()) {
            return;
        }
        String scopedSessionId = rawSession.startsWith("tutor:") ? rawSession : "tutor:" + rawSession.trim();
        summaryRefiner.refineAsync(
                userId,
                scopedSessionId,
                effectiveSummary,
                droppedTranscript,
                llmSummaryMaxTokens,
                llmSummaryTimeoutMs,
                maxSummaryChars,
                stateStore,
                observabilityStore
        );
    }

    /**
     * 高低水位迟滞切分：先按目标条数切到安全边界，若剩余字符仍高于低水位则继续折叠至下一安全边界。
     */
    static int findSafeTailStartWithHysteresis(List<Msg> conversation, int targetKeepMessages, int targetChars) {
        int splitIdx = findSafeTailStart(conversation, targetKeepMessages);
        while (splitIdx > 0 && splitIdx < conversation.size() - 2) {
            int remainingChars = estimateChars(conversation.subList(splitIdx, conversation.size()));
            if (remainingChars <= targetChars) {
                break;
            }
            int nextCandidate = findNextSafeUserBoundary(conversation, splitIdx + 1);
            if (nextCandidate <= splitIdx || nextCandidate >= conversation.size() - 1) {
                break;
            }
            splitIdx = nextCandidate;
        }
        return splitIdx;
    }

    private static int findNextSafeUserBoundary(List<Msg> conversation, int startFrom) {
        for (int i = startFrom; i <= conversation.size() - 2; i++) {
            if (conversation.get(i).getRole() == MsgRole.USER) {
                return i;
            }
        }
        return -1;
    }

    private String buildDroppedTranscript(List<Msg> dropped) {
        StringBuilder sb = new StringBuilder();
        for (Msg msg : dropped) {
            if (msg == null) {
                continue;
            }
            if (msg.getRole() == MsgRole.USER) {
                String q = extractCleanUserQuestion(msg.getTextContent());
                if (!q.isBlank()) {
                    sb.append("学生：").append(truncate(q, 220)).append('\n');
                }
            } else if (msg.getRole() == MsgRole.ASSISTANT) {
                String text = EvidenceAndAntiCheatMiddleware.scrubModelOutput(safeString(msg.getTextContent())).trim();
                if (!text.isBlank()) {
                    sb.append("助教：").append(truncate(text, 240)).append('\n');
                }
            }
        }
        return sb.toString().trim();
    }

    private static String ensureDisclaimer(String summary) {
        String clean = safeString(summary).trim();
        if (clean.isBlank()) {
            return "";
        }
        if (clean.contains(SUMMARY_DISCLAIMER)) {
            return clean;
        }
        return SUMMARY_DISCLAIMER + "\n" + clean;
    }

    /**
     * 计算安全保留尾部起始下标，保证不从 MsgRole.TOOL 或半截工具调用中间切开。
     */
    static int findSafeTailStart(List<Msg> conversation, int keepRecent) {
        int rawSplit = Math.max(0, conversation.size() - keepRecent);
        if (rawSplit <= 0) {
            return 0;
        }
        int candidate = rawSplit;
        // 若落在 TOOL 消息上，向前退至其所属的 ASSISTANT(tool_use) 或更早的 USER
        while (candidate > 0 && conversation.get(candidate).getRole() == MsgRole.TOOL) {
            candidate--;
        }
        // 进一步向前对齐到最近一个 USER 消息或无前序工具链的 ASSISTANT 边界
        while (candidate > 0 && conversation.get(candidate).getRole() != MsgRole.USER) {
            if (conversation.get(candidate).getRole() == MsgRole.ASSISTANT
                    && candidate > 0
                    && conversation.get(candidate - 1).getRole() != MsgRole.TOOL) {
                candidate--;
                continue;
            }
            if (conversation.get(candidate).getRole() == MsgRole.TOOL) {
                candidate--;
                continue;
            }
            break;
        }
        // 若 candidate 是 0，尝试向前推进寻找第一个保留至少 2 条消息且以 USER 开头的下标
        if (candidate <= 0) {
            for (int i = 1; i <= conversation.size() - 2; i++) {
                if (conversation.get(i).getRole() == MsgRole.USER) {
                    return i;
                }
            }
            return 0;
        }
        return candidate;
    }

    /**
     * 供 Redis 会话状态过期或服务重启后水合历史消息时调用，复用相同的防幻觉声明、锚点槽位与压缩收敛规则。
     */
    public static String buildHydratedSummary(
            List<Msg> olderMessages,
            StudentRequestContext reqCtx,
            int maxSummaryChars
    ) {
        if (olderMessages == null || olderMessages.isEmpty()) {
            return "";
        }
        AgentScopeProperties.Compaction tempCfg = new AgentScopeProperties.Compaction();
        tempCfg.setMaxSummaryChars(Math.max(400, maxSummaryChars));
        ContextCompactionMiddleware helper = new ContextCompactionMiddleware(tempCfg);
        String digest = helper.buildDeterministicDigest(olderMessages);
        if (digest.isBlank()) {
            return "";
        }
        return helper.appendAnchorSlots(digest, reqCtx);
    }

    private String buildDeterministicDigest(List<Msg> dropped) {
        List<String> userTopics = new ArrayList<>();
        List<String> assistantConclusions = new ArrayList<>();
        Set<String> toolNames = new LinkedHashSet<>();

        int droppedChars = estimateChars(dropped);
        int maxTopicLen = droppedChars < 600 ? 48 : 80;
        int maxConclusionLen = droppedChars < 600 ? 52 : 96;
        for (Msg msg : dropped) {
            if (msg == null) {
                continue;
            }
            if (msg.getRole() == MsgRole.USER) {
                String question = extractCleanUserQuestion(msg.getTextContent());
                if (!question.isBlank() && userTopics.size() < 4) {
                    userTopics.add(truncate(question, maxTopicLen));
                }
            } else if (msg.getRole() == MsgRole.ASSISTANT) {
                if (msg.getContent() != null) {
                    for (ContentBlock block : msg.getContent()) {
                        if (block instanceof ToolUseBlock tu && tu.getName() != null && !tu.getName().isBlank()) {
                            toolNames.add(tu.getName().trim());
                        }
                    }
                }
                String text = EvidenceAndAntiCheatMiddleware.scrubModelOutput(safeString(msg.getTextContent())).trim();
                if (!text.isBlank() && assistantConclusions.size() < 4) {
                    assistantConclusions.add(firstSentence(text, maxConclusionLen));
                }
            } else if (msg.getRole() == MsgRole.TOOL && msg.getContent() != null) {
                for (ContentBlock block : msg.getContent()) {
                    if (block instanceof ToolResultBlock trb && trb.getName() != null && !trb.getName().isBlank()) {
                        toolNames.add(trb.getName().trim());
                    }
                }
            }
        }

        StringBuilder digest = new StringBuilder();
        if (!userTopics.isEmpty()) {
            digest.append("早期提问：").append(String.join("；", userTopics));
        }
        if (!toolNames.isEmpty()) {
            if (!digest.isEmpty()) {
                digest.append("\n");
            }
            digest.append("已核查工具：").append(String.join("、", toolNames));
        }
        if (!assistantConclusions.isEmpty()) {
            if (!digest.isEmpty()) {
                digest.append("\n");
            }
            digest.append("阶段结论：").append(String.join("；", assistantConclusions));
        }
        // 避免短消息折叠后规则摘要本身比被折叠原文更长
        int maxDigestChars = Math.max(80, Math.min(maxSummaryChars, (droppedChars * 2) / 3));
        if (digest.length() > maxDigestChars) {
            return truncate(digest.toString(), maxDigestChars);
        }
        return digest.toString();
    }

    private String mergeSummary(String previousSummary, String newDigest) {
        String prev = EvidenceAndAntiCheatMiddleware.scrubModelOutput(safeString(previousSummary)).trim();
        String add = EvidenceAndAntiCheatMiddleware.scrubModelOutput(safeString(newDigest)).trim();
        if (add.isBlank()) {
            return truncateTailPreserving(prev, maxSummaryChars);
        }
        if (prev.isBlank()) {
            return truncateTailPreserving(add, maxSummaryChars);
        }
        if (prev.contains(add)) {
            return truncateTailPreserving(prev, maxSummaryChars);
        }
        return truncateTailPreserving(prev + "\n" + add, maxSummaryChars);
    }

    private static String extractCleanUserQuestion(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String withoutAttach = ATTACHMENT_CONTENT_PATTERN.matcher(raw).replaceAll(" ");
        String withoutTags = UNTRUSTED_USER_TAG_PATTERN.matcher(withoutAttach).replaceAll(" ");
        int marker = withoutTags.lastIndexOf("用户提问：");
        if (marker >= 0) {
            withoutTags = withoutTags.substring(marker + "用户提问：".length());
        }
        withoutTags = withoutTags.replaceAll("初始课程知识图谱真实证据[\\s\\S]*?(?=(\\n\\n|$))", " ");
        return withoutTags.replaceAll("\\s+", " ").trim();
    }

    private static int estimateChars(List<Msg> msgs) {
        int total = 0;
        for (Msg msg : msgs) {
            if (msg == null || msg.getContent() == null) {
                continue;
            }
            for (ContentBlock block : msg.getContent()) {
                if (block instanceof TextBlock tb && tb.getText() != null) {
                    total += tb.getText().length();
                } else if (block instanceof ToolUseBlock tu && tu.getInput() != null) {
                    total += tu.getInput().toString().length();
                } else if (block instanceof ToolResultBlock trb && trb.getOutput() != null) {
                    for (ContentBlock out : trb.getOutput()) {
                        if (out instanceof TextBlock otb && otb.getText() != null) {
                            total += otb.getText().length();
                        }
                    }
                }
            }
        }
        return total;
    }

    private static boolean isSummaryInjectionMessage(Msg msg) {
        if (msg == null || msg.getRole() != MsgRole.USER) {
            return false;
        }
        String text = msg.getTextContent();
        return text != null && text.startsWith(SUMMARY_HEADER);
    }

    private static String extractSummaryBody(Msg msg) {
        String text = msg.getTextContent();
        if (text == null || !text.startsWith(SUMMARY_HEADER)) {
            return "";
        }
        return text.substring(SUMMARY_HEADER.length()).trim();
    }

    private static String firstSentence(String text, int maxLen) {
        String cleaned = text.replaceAll("\\s+", " ").trim();
        int sep = -1;
        for (char c : new char[]{'。', '！', '？', '\n'}) {
            int idx = cleaned.indexOf(c);
            if (idx > 0 && (sep == -1 || idx < sep)) {
                sep = idx + 1;
            }
        }
        String slice = sep > 0 ? cleaned.substring(0, sep) : cleaned;
        return truncate(slice, maxLen);
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return safeString(text);
        }
        return text.substring(0, maxLen) + "...";
    }

    private static String truncateTailPreserving(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return safeString(text);
        }
        return "...（早期摘要已折叠）\n" + text.substring(text.length() - Math.max(120, maxLen - 16));
    }

    private static String safeString(String value) {
        return value == null ? "" : value;
    }
}
