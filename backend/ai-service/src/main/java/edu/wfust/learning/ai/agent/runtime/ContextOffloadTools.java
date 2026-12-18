package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore.OffloadReadResult;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 冷外存按需分段读取工具（仅在当前会话已触发大输出卸载后动态暴露给模型）。
 */
@Component
public class ContextOffloadTools {
    public static final String TOOL_READ_OFFLOADED = "read_offloaded_context";

    private final ContextOffloadStore offloadStore;
    private final AgentScopeProperties properties;

    public ContextOffloadTools(ContextOffloadStore offloadStore, AgentScopeProperties properties) {
        this.offloadStore = offloadStore;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
    }

    @Tool(
            name = TOOL_READ_OFFLOADED,
            description = "分段读取先前已被卸载到冷外存的工具完整输出正文（必须提供 artifact_id，可选 offset 与 limit 字符长度，仅限当前登录学生本会话读取）。"
    )
    public String readOffloadedContext(
            @ToolParam(name = "artifact_id", description = "冷外存工件 ID（例如 off-1-a1b2c3d4）") String artifactId,
            @ToolParam(name = "offset", required = false, description = "起始字符偏移量（>= 0，默认 0）") Integer offset,
            @ToolParam(name = "limit", required = false, description = "单次读取字符数（200~2400，默认 1800）") Integer limit,
            StudentRequestContext ctx
    ) {
        if (ctx == null) {
            return "安全拦截：缺少学生请求上下文，禁止读取冷外存。";
        }
        if (!AclSafeRedisContextOffloadStore.isSafeArtifactId(artifactId)) {
            return "参数校验失败：artifact_id 格式不合法，请提供工具卸载提示中的完整 artifact_id。";
        }
        int safeOffset = offset == null ? 0 : Math.max(0, offset);
        int maxBound = Math.max(400, Math.min(2400, properties.getToolOutputMaxChars()));
        int safeLimit = limit == null ? Math.min(1800, maxBound) : Math.max(200, Math.min(maxBound, limit));

        String ownerUserId = AclSafeRedisContextOffloadStore.resolveOwnerUserId(ctx);
        String ownerSessionId = AclSafeRedisContextOffloadStore.resolveOwnerSessionId(ctx);
        Optional<OffloadReadResult> sliced = offloadStore.readSlice(
                ownerUserId, ownerSessionId, artifactId.trim(), safeOffset, safeLimit);
        if (sliced.isEmpty()) {
            return "未找到冷外存工件「" + artifactId.trim() + "」（可能已过期或无跨账号/跨会话访问权限）。";
        }
        if (ctx.observabilityStore() != null) {
            ctx.observabilityStore().recordOffloadRead();
        }
        OffloadReadResult res = sliced.get();
        String scrubbedChunk = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(res.content()));
        return "[offload_artifact=" + res.artifactId()
                + ", source_tool=" + res.toolName()
                + ", range=" + res.offset() + ".." + res.endOffset() + "/" + res.totalChars()
                + ", hasMore=" + res.hasMore() + "]\n"
                + (scrubbedChunk == null ? "" : scrubbedChunk);
    }
}
