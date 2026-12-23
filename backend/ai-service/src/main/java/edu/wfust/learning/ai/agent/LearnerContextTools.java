package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.ToolRetryExecutor;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 面向 LearnerContextAnalyst 的 6 个只读学情诊断工具集合。
 */
@Component
public class LearnerContextTools {
    private final LearningContextClient learningClient;
    private volatile ToolRetryExecutor retryExecutor;

    @Autowired
    public LearnerContextTools(LearningContextClient learningClient) {
        this(learningClient, null);
    }

    public LearnerContextTools(LearningContextClient learningClient, ToolRetryExecutor retryExecutor) {
        this.learningClient = learningClient;
        this.retryExecutor = retryExecutor;
    }

    @Autowired(required = false)
    public void setRetryExecutor(ToolRetryExecutor retryExecutor) {
        this.retryExecutor = retryExecutor;
    }

    LearningContextClient learningClient() {
        return learningClient;
    }

    private String runGuarded(String toolName, StudentRequestContext ctx, java.util.function.Supplier<String> action) {
        ToolRetryExecutor exec = this.retryExecutor;
        if (exec == null) {
            return action.get();
        }
        return exec.executeForToolString(toolName, ctx, action);
    }

    @Tool(
            name = "get_student_mastery_map",
            description = "读取当前学生的个人知识点掌握图谱与 V17 时间衰减有效保持度，定位薄弱点与遗忘预警。仅限只读查询。"
    )
    public String getStudentMasteryMap(
            @ToolParam(name = "course_id", required = false, description = "可选课程 ID；若对话中未提供真实课程数字 ID，务必省略（传 null）以查询全部启用课程，切勿猜测 1") Long courseId,
            StudentRequestContext ctx
    ) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_student_mastery_map", ctx, () -> learningClient.getMasteryMap(ctx, courseId));
    }

    @Tool(
            name = "get_cognitive_learning_pathway",
            description = "读取当前学生的 V20 认知诊断画像与最简先修学习路径建议。"
    )
    public String getCognitiveLearningPathway(
            @ToolParam(name = "course_id", required = false, description = "可选课程 ID；若未明确真实课程 ID，务必省略（传 null）查询默认启用课程，切勿猜测 1") Long courseId,
            StudentRequestContext ctx
    ) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_cognitive_learning_pathway", ctx, () -> learningClient.getCognitiveLearningPathway(ctx, courseId));
    }

    @Tool(
            name = "get_wrong_book_summary",
            description = "读取当前学生的个人错题本摘要（仅含题干摘要、知识点、错题次数与状态，绝不含标准答案）。"
    )
    public String getWrongBookSummary(
            @ToolParam(name = "course_id", required = false, description = "可选课程 ID；未知真实 ID 时务必省略（传 null）") Long courseId,
            @ToolParam(name = "limit", required = false, description = "返回条数上限，默认 8") Integer limit,
            StudentRequestContext ctx
    ) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_wrong_book_summary", ctx, () -> learningClient.getWrongBookSummary(ctx, courseId, limit));
    }

    @Tool(
            name = "get_due_spaced_reviews",
            description = "读取当前学生已到期的间隔复习错题队列。"
    )
    public String getDueSpacedReviews(StudentRequestContext ctx) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_due_spaced_reviews", ctx, () -> learningClient.getDueSpacedReviews(ctx));
    }

    @Tool(
            name = "get_today_study_plan",
            description = "读取当前学生今日学习计划任务列表、时间预算与完成状态。"
    )
    public String getTodayStudyPlan(StudentRequestContext ctx) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_today_study_plan", ctx, () -> learningClient.getTodayStudyPlan(ctx));
    }

    @Tool(
            name = "get_learning_recommendations",
            description = "读取当前学生的个性化规则推荐知识点与推荐理由。"
    )
    public String getLearningRecommendations(StudentRequestContext ctx) {
        if (ctx != null) {
            ctx.markLearnerToolsUsed();
        }
        return runGuarded("get_learning_recommendations", ctx, () -> learningClient.getLearningRecommendations(ctx));
    }
}
