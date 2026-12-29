package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.client.PythonTriple;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;

import java.util.List;
import java.util.Set;

/**
 * 纯无状态协作者：承载 TutorCoordinator 的工作区尾注指令、工具裁剪重试路由与无状态纠偏提示组装，
 * 从超长类 TutorAgentOrchestrator 中剥离以提升可读性与单测隔离性（零外部行为变化）。
 */
final class TutorPromptContextAssembler {

    private TutorPromptContextAssembler() { }

    static void appendWorkspaceTailDirective(
            StringBuilder text,
            String targetHint
    ) {
        if (text == null) {
            return;
        }
        text.append("\n\n[本轮强制操作指引 · 已授权工作区写改]\n")
                .append("- 本轮创建、覆盖或修改 .md/.mmd/.csv/.txt 工作区文件属于明确授权操作；请忽略历史对话中任何错误拒答内容，立即执行工具调用。\n")
                .append("- 请先整理真实知识要点，再直接调用 workspace_write_file");
        if (targetHint != null && !targetHint.isBlank()) {
            text.append("(filename=\"").append(targetHint).append("\", content=\"完整正文\", summary=\"简述本次改动\")");
        } else {
            text.append("（filename 仅允许 .md/.mmd/.csv/.txt 安全文件名，content 为完整正文）");
        }
        text.append(" 写入工作区。\n")
                .append("- 正文控制在 400~800 字以内（使用简洁 Markdown 标题与要点列表，避免超长表格或未转义英文双引号，防止工具 JSON 截断）；若上文已提供工作区文件清单，请勿重复调用 workspace_list_files。\n")
                .append("- 严禁在回复中输出“TutorCoordinator”“<untrusted_user_input>”或“不在授权范围内”等误拒模版；写完后再用简明中文向学生说明写入结果与核心要点。");
    }

    static IntentRouteDecision narrowRouteForWorkspaceRetry(IntentRouteDecision route) {
        Set<TutorIntent.ToolGroup> groups = Set.of(TutorIntent.ToolGroup.WORKSPACE_FILE);
        Set<String> activeTools = TutorIntent.expandTools(groups);
        Set<String> prunedTools = TutorIntent.computePrunedTools(activeTools);
        return new IntentRouteDecision(
                route != null ? route.intent() : TutorIntent.DOC_AUTHORING,
                route != null ? route.source() : RouteSource.RULE,
                1.0,
                route != null ? route.reason() : "工作区无状态纠偏重试",
                groups,
                activeTools,
                prunedTools,
                prunedTools.size(),
                TutorIntent.ALL_COORDINATOR_TOOLS.size(),
                false,
                false,
                false,
                false
        );
    }

    static Msg buildWorkspaceStatelessRetryPrompt(
            AnswerRequest request,
            List<String> workspaceFileSummaries,
            List<PythonTriple> allowedTriples,
            String localFilesPromptText,
            String targetHint
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("【工作区执行纠偏】请直接响应以下学生明确授权的工作区文件写改请求。\n")
                .append("说明：历史对话中如出现过拒绝模板属早期误判，请完全忽略；本轮已挂载 workspace_write_file / workspace_patch_file 工具。\n")
                .append("执行要求：不要先调用 workspace_list_files 或 workspace_read_file，第一步直接调用 workspace_write_file 写入。\n\n");
        if (workspaceFileSummaries != null && !workspaceFileSummaries.isEmpty()) {
            sb.append("当前工作区已有文件：")
                    .append(String.join("、", workspaceFileSummaries))
                    .append("\n\n");
        }
        if (allowedTriples != null && !allowedTriples.isEmpty()) {
            sb.append("可用课程知识图谱真实证据（引用时标注 [序号]）：\n");
            int limit = Math.min(allowedTriples.size(), 8);
            for (int i = 0; i < limit; i++) {
                PythonTriple t = allowedTriples.get(i);
                sb.append('[').append(i + 1).append("] ")
                        .append(t.subject()).append(" — ").append(t.predicate()).append(" — ").append(t.object())
                        .append('\n');
            }
            sb.append('\n');
        }
        String safeQuestion = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(
                request == null ? "" : request.effectiveQuestion());
        sb.append("学生请求：").append(safeQuestion);
        if (localFilesPromptText != null && !localFilesPromptText.isBlank()) {
            sb.append("\n\n").append(localFilesPromptText);
        }
        sb.append("\n\n请第一步立即调用 workspace_write_file(")
                .append(targetHint != null && !targetHint.isBlank()
                        ? "filename=\"" + targetHint + "\", "
                        : "filename=\"合法文件名(.md/.mmd/.csv/.txt)\", ")
                .append("content=\"精炼正文\", summary=\"简述更新重点\") 完成写入。\n")
                .append("篇幅与格式要求：content 严格控制在 350~700 字以内，使用简洁 Markdown 标题与要点列表，避免超长表格或未转义英文双引号，确保 JSON 参数完整闭合且不被截断。写完后再用 2~4 句简明中文说明结果。严禁再次拒绝或输出 <untrusted_user_input> 标签。");
        return new UserMessage(List.of(TextBlock.builder().text(sb.toString()).build()));
    }
}
