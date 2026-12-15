package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.ProposalReceipt;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 面向 TutorCoordinator 的 4 个 HITL 学习闭环写提案工具：
 * - 纵深防御：方法体严禁直连数据库或直接发送 HTTP 写请求；
 * - 所有写入提案必须先经由 ThreeStateToolPermissionMiddleware（ASK 策略）审核签发待确认卡片并等待学生点击确认。
 */
@Component
public class TutorWriteProposalTools {

    @Tool(
            name = "propose_create_learning_note",
            description = "提议将本轮核心概念辨析、易错要点或图谱结论保存为学生的个人学习笔记（仅生成待学生审批的确认卡片，不会直接写入）。调用前请确保从学情工具获取了真实的 knowledge_point_id 或 section_id。"
    )
    public String proposeCreateLearningNote(
            @ToolParam(name = "knowledge_point_id", required = false, description = "知识点正整数 ID（与 section_id 二选一）") Long knowledgePointId,
            @ToolParam(name = "section_id", required = false, description = "课程小节正整数 ID（无知识点 ID 时使用）") Long sectionId,
            @ToolParam(name = "knowledge_point_name", required = false, description = "知识点或小节名称") String knowledgePointName,
            @ToolParam(name = "title", description = "简洁清晰的笔记标题，不超过 80 字") String title,
            @ToolParam(name = "content", description = "结构化 Markdown 笔记正文（严禁含未作答标准答案）") String content,
            @ToolParam(name = "tags", required = false, description = "可选标签列表，最多 6 个") List<String> tags,
            @ToolParam(name = "rationale", required = false, description = "生成该笔记提案的学习原因") String rationale,
            StudentRequestContext ctx
    ) {
        return consumeVerifiedReceipt(HitlActionType.CREATE_LEARNING_NOTE.toolName(), ctx);
    }

    @Tool(
            name = "propose_create_flashcard",
            description = "提议将指定薄弱知识点加入 V18 主动回忆概念闪卡立即复习队列（仅生成待确认卡片，需学生确认后执行）。"
    )
    public String proposeCreateFlashcard(
            @ToolParam(name = "knowledge_point_id", description = "知识点正整数 ID（需来自学情工具真实返回）") Long knowledgePointId,
            @ToolParam(name = "knowledge_point_name", required = false, description = "知识点名称") String knowledgePointName,
            @ToolParam(name = "rationale", required = false, description = "建议加入闪卡巩固的原因") String rationale,
            StudentRequestContext ctx
    ) {
        return consumeVerifiedReceipt(HitlActionType.CREATE_FLASHCARD.toolName(), ctx);
    }

    @Tool(
            name = "propose_add_study_plan_item",
            description = "提议向学生今日学习计划追加一条专项任务（REVIEW 错题复习 / READING 课程阅读 / PRACTICE 专项练习；仅生成待确认卡片，需学生确认后加入）。"
    )
    public String proposeAddStudyPlanItem(
            @ToolParam(name = "task_type", description = "任务类型：REVIEW、READING 或 PRACTICE") String taskType,
            @ToolParam(name = "target_id", required = false, description = "错题 ID / 小节 ID / 题目 ID（REVIEW 类型必填）") Long targetId,
            @ToolParam(name = "knowledge_point_id", required = false, description = "知识点 ID（READING 或 PRACTICE 缺 target_id 时使用）") Long knowledgePointId,
            @ToolParam(name = "target_title", required = false, description = "任务标题预览") String targetTitle,
            @ToolParam(name = "minutes", required = false, description = "建议时长（5–60 分钟）") Integer minutes,
            @ToolParam(name = "reason", required = false, description = "加入今日计划的原因说明") String reason,
            StudentRequestContext ctx
    ) {
        return consumeVerifiedReceipt(HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(), ctx);
    }

    @Tool(
            name = "propose_schedule_wrong_review",
            description = "提议将学生本人的某道未掌握错题优先纳入间隔复习队列立即复习（仅生成待确认卡片，需学生确认后生效）。"
    )
    public String proposeScheduleWrongReview(
            @ToolParam(name = "wrong_question_id", description = "学生错题本中的 wrongQuestionId（正整数）") Long wrongQuestionId,
            @ToolParam(name = "knowledge_point_name", required = false, description = "所属知识点名称") String knowledgePointName,
            @ToolParam(name = "question_summary", required = false, description = "错题题干摘要（严禁含标准答案）") String questionSummary,
            @ToolParam(name = "rationale", required = false, description = "优先安排复习的诊断原因") String rationale,
            StudentRequestContext ctx
    ) {
        return consumeVerifiedReceipt(HitlActionType.SCHEDULE_WRONG_REVIEW.toolName(), ctx);
    }

    private static String consumeVerifiedReceipt(String toolName, StudentRequestContext ctx) {
        if (ctx == null) {
            return "安全拦截：缺少学生请求上下文，未生成写入提案。";
        }
        ProposalReceipt receipt = ctx.consumeProposalReceipt(toolName);
        if (receipt == null) {
            return "安全拦截：写提案必须通过三态权限引擎审核签发，禁止直接调用。";
        }
        return receipt.receiptText();
    }
}
