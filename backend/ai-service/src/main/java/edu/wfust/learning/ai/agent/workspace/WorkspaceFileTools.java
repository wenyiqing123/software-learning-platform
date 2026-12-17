package edu.wfust.learning.ai.agent.workspace;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentExecutionModels.ProposalReceipt;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileListResponse;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceFileView;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceWriteResult;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

/**
 * 面向 TutorCoordinator 的会话级隔离沙箱工作区文件工具集（严禁子智能体调用写工具）。
 */
@Component
public class WorkspaceFileTools {
    public static final String TOOL_WRITE_FILE = "workspace_write_file";
    public static final String TOOL_PATCH_FILE = "workspace_patch_file";
    public static final String TOOL_READ_FILE = "workspace_read_file";
    public static final String TOOL_LIST_FILES = "workspace_list_files";

    private static final int READ_MAX_CHARS = 3200;

    private final SessionWorkspaceFileService fileService;
    private final AgentScopeProperties properties;

    public WorkspaceFileTools(SessionWorkspaceFileService fileService, AgentScopeProperties properties) {
        this.fileService = fileService;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
    }

    @Tool(
            name = TOOL_WRITE_FILE,
            description = "在当前学生的隔离会话工作区创建、覆盖或改写指定文件名（仅允许 .md/.mmd/.csv/.txt，单文件上限 256KB）的 UTF-8 文本内容（包括复习讲义、架构图、复习清单以及按学生要求修改/替换的文档正文）。"
    )
    public String workspaceWriteFile(
            @ToolParam(name = "filename", description = "安全文件名（含后缀 .md / .mmd / .csv / .txt），例如 需求分析讲义.md 或 test.txt") String filename,
            @ToolParam(name = "content", description = "修改或生成的完整 UTF-8 文本正文（严禁包含任何测验标准答案或系统模板文字）") String content,
            @ToolParam(name = "summary", required = false, description = "一句话说明本次生成或更新的内容重点") String summary,
            StudentRequestContext ctx
    ) {
        if (ctx == null || ctx.rawSessionId() == null || ctx.rawSessionId().isBlank()) {
            return "工作区写入未执行：当前对话尚无持久化会话 ID，请先引导学生在文本中阅读。";
        }
        if (properties.getWorkspace().isAskBeforeWrite()) {
            ProposalReceipt receipt = ctx.consumeProposalReceipt(TOOL_WRITE_FILE);
            if (receipt == null) {
                return "安全拦截：当前策略要求学生确认后再写入沙箱工作区，禁止直接落盘。";
            }
            return receipt.receiptText();
        }
        try {
            WorkspaceWriteResult result = fileService.writeFile(ctx.userId(), ctx.rawSessionId(), filename, content, summary);
            ctx.markWorkspaceWriteCalled();
            ctx.recordWorkspaceFileSummary(result.file().filename(), result.file().summary());
            ctx.emitTrace("workspace_file_updated", result.sseEvent().toSseMap());
            return "已写入学习产物「" + result.file().filename() + "」（版本 v" + result.file().revision()
                    + "，大小 " + result.file().sizeBytes() + " 字节，" + result.file().summary() + "）。学生可在右上角「学习产物工作区」查看渲染预览、对比修订差异、下载或一键转存个人笔记。";
        } catch (AiFailure ex) {
            return "工作区写入被安全或配额规则拒绝：" + ex.getMessage();
        }
    }

    @Tool(
            name = TOOL_PATCH_FILE,
            description = "对当前会话工作区已有文件执行精确局部修订并生成 Diff 修订记录。targetSnippet 必须与原文中连续一段精确且唯一匹配。"
    )
    public String workspacePatchFile(
            @ToolParam(name = "filename", description = "已有工作区文件名（如 需求分析讲义.md）") String filename,
            @ToolParam(name = "target_snippet", description = "原文中拟替换的唯一精确文本片段") String targetSnippet,
            @ToolParam(name = "replacement_snippet", description = "替换后的新文本片段") String replacementSnippet,
            @ToolParam(name = "reason", required = false, description = "本次局部修订的原因说明") String reason,
            StudentRequestContext ctx
    ) {
        if (ctx == null || ctx.rawSessionId() == null || ctx.rawSessionId().isBlank()) {
            return "工作区修订未执行：当前对话尚无持久化会话 ID。";
        }
        if (properties.getWorkspace().isAskBeforeWrite()) {
            ProposalReceipt receipt = ctx.consumeProposalReceipt(TOOL_PATCH_FILE);
            if (receipt == null) {
                return "安全拦截：当前策略要求学生确认后再修订沙箱工作区，禁止直接改写。";
            }
            return receipt.receiptText();
        }
        try {
            WorkspaceWriteResult result = fileService.patchFile(
                    ctx.userId(), ctx.rawSessionId(), filename, targetSnippet, replacementSnippet, reason);
            ctx.markWorkspaceWriteCalled();
            ctx.recordWorkspaceFileSummary(result.file().filename(), result.file().summary());
            ctx.emitTrace("workspace_file_updated", result.sseEvent().toSseMap());
            return "已精确修订「" + result.file().filename() + "」（版本 v" + result.file().revision()
                    + "，+" + result.file().addedLines() + "/-" + result.file().removedLines()
                    + " 行，" + result.file().summary() + "）。";
        } catch (AiFailure ex) {
            if ("WORKSPACE_FILE_NOT_FOUND".equals(ex.code())) {
                return "当前工作区尚未创建「" + filename + "」，无法使用局部修订；请立即改用 workspace_write_file 工具创建并写入「" + filename + "」的完整修改后内容。";
            }
            return "工作区局部修订未通过校验：" + ex.getMessage();
        }
    }

    @Tool(
            name = TOOL_READ_FILE,
            description = "读取当前会话工作区指定学习产物的正文内容，便于在继续对话时查阅原文并开展精确局部修订。"
    )
    public String workspaceReadFile(
            @ToolParam(name = "filename", description = "工作区文件名（如 需求分析讲义.md）") String filename,
            StudentRequestContext ctx
    ) {
        if (ctx == null || ctx.rawSessionId() == null || ctx.rawSessionId().isBlank()) {
            return "当前对话暂无持久化会话工作区。";
        }
        try {
            String raw = fileService.readFile(ctx.userId(), ctx.rawSessionId(), filename);
            if (raw.length() > READ_MAX_CHARS) {
                return raw.substring(0, READ_MAX_CHARS) + "\n...（文件较长已截断，完整内容请学生在工作区抽屉下载查看）";
            }
            return raw;
        } catch (AiFailure ex) {
            return "读取工作区文件失败：" + ex.getMessage();
        }
    }

    @Tool(
            name = TOOL_LIST_FILES,
            description = "列出当前学生当前对话的隔离沙箱工作区全部已有学习产物名称、版本、大小和最近摘要。"
    )
    public String workspaceListFiles(StudentRequestContext ctx) {
        if (ctx == null || ctx.rawSessionId() == null || ctx.rawSessionId().isBlank()) {
            return "当前对话暂无持久化会话工作区文件。";
        }
        try {
            WorkspaceFileListResponse list = fileService.listFiles(ctx.userId(), ctx.rawSessionId());
            if (list.files().isEmpty()) {
                return "当前会话沙箱工作区暂无学习产物文件（0 个文件，上限 " + list.maxFiles() + " 个）。若需按学生要求新建、写入或覆盖指定文件名，请直接调用 workspace_write_file(filename, content, summary) 创建并写入完整正文。";
            }
            StringBuilder sb = new StringBuilder("当前会话沙箱工作区共 ")
                    .append(list.fileCount()).append(" 个文件（已用 ")
                    .append(list.totalBytes()).append('/').append(list.maxSessionBytes()).append(" 字节）：\n");
            for (WorkspaceFileView file : list.files()) {
                ctx.recordWorkspaceFileSummary(file.filename(), file.summary());
                sb.append("- ").append(file.filename())
                        .append("（v").append(file.revision())
                        .append("，").append(file.sizeBytes()).append("B）：")
                        .append(file.summary()).append('\n');
            }
            return sb.toString().trim();
        } catch (AiFailure ex) {
            return "获取工作区文件清单失败：" + ex.getMessage();
        }
    }
}
