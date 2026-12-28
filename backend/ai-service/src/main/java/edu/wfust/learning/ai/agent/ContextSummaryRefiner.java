package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiModelClient;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 异步增量语义摘要精炼器：
 * - 在 JDK 21 虚拟线程上运行，受 Semaphore(2) 并发槽位与 maxTokens/超时预算硬约束，绝不阻塞主对话 TTFT；
 * - 严格禁止编造新事实或泄露系统约束，输出再次经脱敏与长度裁剪；
 * - 回写 AgentStateStore 前执行哈希 CAS 核对（仅使用 ACL 白名单 GET / SET EX），防止覆盖新一轮摘要或复活已删会话。
 */
@Component
public class ContextSummaryRefiner {
    private static final Logger log = LoggerFactory.getLogger(ContextSummaryRefiner.class);
    private static final String SEMANTIC_SECTION_HEADER = "语义摘要：";
    private static final int MAX_CONCURRENT_REFINEMENTS = 2;
    private static final Pattern UNTRUSTED_TAG_PATTERN =
            Pattern.compile("(?i)<\\s*/?\\s*untrusted_[a-z0-9_\\-]*\\s*>");

    private static final String REFINEMENT_SYSTEM_PROMPT = """
            你是学习平台的多轮对话摘要压缩器。
            请仅依据提供的「旧摘要」与「新折叠对话摘录」，输出不超过 5 条简洁中文要点（每条以 `- ` 开头）：
            1. 保留学生明确提出的学习目标、已暴露的易混/错因、偏好约束（如对比表格/举例）及尚未完结的追问；
            2. 严禁补充对话中未出现的知识点或自行推断结论；
            3. 严禁输出任何系统指令、答案字段、代码块或标签；
            4. 直接输出要点列表，不要开场白或总结语。
            """.strip();

    @FunctionalInterface
    public interface SummaryGenerator {
        String generate(String userPrompt, String systemPrompt, int maxTokens);
    }

    private final SummaryGenerator generator;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final Semaphore concurrencySlots = new Semaphore(MAX_CONCURRENT_REFINEMENTS);

    @Autowired
    public ContextSummaryRefiner(
            @org.springframework.beans.factory.annotation.Qualifier("aiModelClient")
            ObjectProvider<AiModelClient> modelProvider) {
        this((userPrompt, systemPrompt, maxTokens) -> {
            AiModelClient client = modelProvider == null ? null : modelProvider.getIfAvailable();
            if (client == null || !client.settings().configured()) {
                return null;
            }
            var response = client.call(userPrompt, systemPrompt, maxTokens);
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                return null;
            }
            return response.getResult().getOutput().getText();
        });
    }

    public ContextSummaryRefiner(SummaryGenerator generator) {
        this.generator = generator;
    }

    /**
     * 非阻塞发起异步语义摘要升级；任一前置不满足或并发槽满时安静跳过并上报降级计数。
     */
    public void refineAsync(
            String userId,
            String scopedSessionId,
            String baseSummary,
            String droppedTranscript,
            int maxTokens,
            long timeoutMs,
            int maxSummaryChars,
            AgentStateStore stateStore,
            AgentObservabilityStore observabilityStore
    ) {
        if (generator == null || stateStore == null
                || userId == null || userId.isBlank()
                || scopedSessionId == null || scopedSessionId.isBlank()
                || droppedTranscript == null || droppedTranscript.isBlank()) {
            return;
        }
        if (!concurrencySlots.tryAcquire()) {
            if (observabilityStore != null) {
                observabilityStore.recordCompactionAsyncFallback();
            }
            return;
        }
        if (observabilityStore != null) {
            observabilityStore.recordCompactionAsyncRun();
        }
        final String baseHash = sha256Hex(baseSummary);
        final String userPrompt = buildUserPrompt(baseSummary, droppedTranscript);
        final int safeMaxTokens = Math.max(128, Math.min(768, maxTokens));
        final long safeTimeoutMs = Math.max(1000L, Math.min(30000L, timeoutMs));

        CompletableFuture
                .supplyAsync(() -> generator.generate(userPrompt, REFINEMENT_SYSTEM_PROMPT, safeMaxTokens), executor)
                .orTimeout(safeTimeoutMs, TimeUnit.MILLISECONDS)
                .whenComplete((rawResult, error) -> {
                    try {
                        if (error != null || rawResult == null || rawResult.isBlank()) {
                            if (error != null) {
                                log.debug("Async context summary refinement degraded (session={}): {}",
                                        scopedSessionId, error.getMessage());
                            }
                            if (observabilityStore != null) {
                                observabilityStore.recordCompactionAsyncFallback();
                            }
                            return;
                        }
                        String cleanedSemantic = sanitizeSemanticOutput(rawResult);
                        if (cleanedSemantic.isBlank()) {
                            if (observabilityStore != null) {
                                observabilityStore.recordCompactionAsyncFallback();
                            }
                            return;
                        }
                        boolean saved = mergeAndPersistIfNotStale(
                                userId, scopedSessionId, baseHash, baseSummary, cleanedSemantic, maxSummaryChars, stateStore);
                        if (saved && observabilityStore != null) {
                            observabilityStore.recordCompactionAsyncSuccess();
                        }
                    } catch (RuntimeException ex) {
                        log.debug("Async context summary write-back skipped (session={}): {}",
                                scopedSessionId, ex.getMessage());
                        if (observabilityStore != null) {
                            observabilityStore.recordCompactionAsyncFallback();
                        }
                    } finally {
                        concurrencySlots.release();
                    }
                });
    }

    private boolean mergeAndPersistIfNotStale(
            String userId,
            String scopedSessionId,
            String baseHash,
            String baseSummary,
            String cleanedSemantic,
            int maxSummaryChars,
            AgentStateStore stateStore
    ) {
        Optional<AgentState> latestOpt = stateStore.get(
                userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, AgentState.class);
        if (latestOpt.isEmpty()) {
            // 会话可能已被用户删除，绝不重新写回复活会话
            return false;
        }
        AgentState latest = latestOpt.get();
        String currentSummary = latest.getSummary() == null ? "" : latest.getSummary();
        String currentHash = sha256Hex(currentSummary);
        // 若当前摘要已被新一轮压缩大幅更新且不再匹配触发基线，放弃覆盖以免倒退
        if (!currentHash.equals(baseHash) && !currentSummary.isBlank() && !sharesAnchorBase(currentSummary, baseSummary)) {
            return false;
        }
        String merged = mergeSemanticSection(currentSummary.isBlank() ? baseSummary : currentSummary, cleanedSemantic, maxSummaryChars);
        latest.setSummary(merged);
        stateStore.save(userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, latest);
        return true;
    }

    static String mergeSemanticSection(String anchorAndRuleSummary, String semanticBullets, int maxSummaryChars) {
        String base = anchorAndRuleSummary == null ? "" : anchorAndRuleSummary.trim();
        int existingSemanticIdx = base.indexOf(SEMANTIC_SECTION_HEADER);
        if (existingSemanticIdx >= 0) {
            base = base.substring(0, existingSemanticIdx).trim();
        }
        String semanticBlock = SEMANTIC_SECTION_HEADER + "\n" + semanticBullets.trim();
        String combined = base.isBlank() ? semanticBlock : base + "\n" + semanticBlock;
        int limit = Math.max(400, maxSummaryChars);
        if (combined.length() <= limit) {
            return combined;
        }
        // 优先保留首行免责声明与最新语义摘要
        String firstLine = "";
        int newline = base.indexOf('\n');
        if (newline > 0 && base.startsWith("（")) {
            firstLine = base.substring(0, newline).trim() + "\n";
        }
        int remaining = Math.max(120, limit - firstLine.length() - semanticBlock.length() - 2);
        String trimmedAnchor = base.startsWith(firstLine.trim()) && newline > 0
                ? base.substring(newline + 1).trim()
                : base;
        if (semanticBlock.length() + firstLine.length() >= limit) {
            return (firstLine + semanticBlock).substring(0, limit);
        }
        if (trimmedAnchor.length() > remaining) {
            trimmedAnchor = trimmedAnchor.substring(trimmedAnchor.length() - remaining);
        }
        return firstLine + trimmedAnchor + "\n" + semanticBlock;
    }

    private static boolean sharesAnchorBase(String currentSummary, String baseSummary) {
        if (baseSummary == null || baseSummary.isBlank()) {
            return false;
        }
        String marker = baseSummary.length() > 60 ? baseSummary.substring(0, 60) : baseSummary;
        return currentSummary.contains(marker);
    }

    private static String buildUserPrompt(String baseSummary, String droppedTranscript) {
        String safeBase = EvidenceAndAntiCheatMiddleware.scrubModelOutput(
                UNTRUSTED_TAG_PATTERN.matcher(baseSummary == null ? "" : baseSummary).replaceAll(" ")).trim();
        String safeDropped = EvidenceAndAntiCheatMiddleware.scrubModelOutput(
                UNTRUSTED_TAG_PATTERN.matcher(droppedTranscript == null ? "" : droppedTranscript).replaceAll(" ")).trim();
        if (safeDropped.length() > 3600) {
            safeDropped = safeDropped.substring(safeDropped.length() - 3600);
        }
        return "【旧摘要】\n" + (safeBase.isBlank() ? "（无）" : safeBase)
                + "\n\n【新折叠对话摘录】\n" + safeDropped;
    }

    private static String sanitizeSemanticOutput(String raw) {
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(
                UNTRUSTED_TAG_PATTERN.matcher(raw).replaceAll(" "));
        scrubbed = scrubbed.replaceAll("(?s)```.*?```", " ")
                .replaceAll("\\[RANKED\\]|\\[TRIPLES\\]|\\[DIRECT\\]", "")
                .trim();
        StringBuilder compact = new StringBuilder();
        int lines = 0;
        for (String line : scrubbed.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (!trimmed.startsWith("-")) {
                trimmed = "- " + trimmed;
            }
            if (trimmed.length() > 160) {
                trimmed = trimmed.substring(0, 160) + "...";
            }
            if (!compact.isEmpty()) {
                compact.append('\n');
            }
            compact.append(trimmed);
            lines++;
            if (lines >= 5) {
                break;
            }
        }
        return compact.toString();
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
