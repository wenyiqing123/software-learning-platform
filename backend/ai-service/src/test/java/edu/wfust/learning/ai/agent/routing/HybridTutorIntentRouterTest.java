package edu.wfust.learning.ai.agent.routing;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.ThreeStateToolPermissionMiddleware;
import edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier;
import edu.wfust.learning.ai.agent.routing.TutorIntent.ToolGroup;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;
import io.agentscope.core.permission.PermissionBehavior;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HybridTutorIntentRouterTest {

    private HybridTutorIntentRouter newRouter(
            AgentScopeProperties properties,
            HybridTutorIntentRouter.L2IntentClassifier l2
    ) {
        return new HybridTutorIntentRouter(
                properties,
                new ComplexLearningQueryClassifier(properties),
                new ObjectMapper(),
                l2
        );
    }

    @Test
    void explicitSlashCommandsAndIntentHintTakePriorityOverTextRules() {
        AgentScopeProperties props = new AgentScopeProperties();
        AtomicInteger l2Calls = new AtomicInteger();
        HybridTutorIntentRouter router = newRouter(props, (s, u, t, m) -> {
            l2Calls.incrementAndGet();
            return "{}";
        });

        AnswerRequest planReq = new AnswerRequest("/plan 请帮我先诊断错题再整理复习资料", QaMode.RANKED);
        IntentRouteDecision planRoute = router.route(planReq, null);
        assertThat(planRoute.intent()).isEqualTo(TutorIntent.DIAGNOSIS_AND_PLAN);
        assertThat(planRoute.source()).isEqualTo(RouteSource.EXPLICIT);
        assertThat(planRoute.requiresPlan()).isTrue();
        assertThat(planRoute.planExplicitlyRequested()).isTrue();

        AnswerRequest feynmanReq = new AnswerRequest("/feynman 软件生命周期是什么", QaMode.RANKED);
        IntentRouteDecision feynmanRoute = router.route(feynmanReq, null);
        assertThat(feynmanRoute.intent()).isEqualTo(TutorIntent.SOCRATIC_OR_FEYNMAN);
        assertThat(feynmanRoute.source()).isEqualTo(RouteSource.EXPLICIT);
        assertThat(feynmanRoute.suggestFeynmanTab()).isTrue();

        AnswerRequest hintOverride = new AnswerRequest(
                "什么是等价类划分？", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "sess-1", false, "doc", List.of()
        );
        IntentRouteDecision hintRoute = router.route(hintOverride, null);
        assertThat(hintRoute.intent()).isEqualTo(TutorIntent.DOC_AUTHORING);
        assertThat(hintRoute.source()).isEqualTo(RouteSource.EXPLICIT);
        assertThat(hintRoute.activeToolGroups()).containsExactlyInAnyOrder(
                ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE);

        assertThat(l2Calls.get()).isZero();
    }

    @Test
    void l1DeterministicRulesPruneToolGroupsAndApplyRuntimeDenyBarrier() {
        AgentScopeProperties props = new AgentScopeProperties();
        AtomicInteger l2Calls = new AtomicInteger();
        HybridTutorIntentRouter router = newRouter(props, (s, u, t, m) -> {
            l2Calls.incrementAndGet();
            return "{}";
        });

        IntentRouteDecision conceptRoute = router.route(new AnswerRequest("什么是黑盒测试？", QaMode.RANKED), null);
        assertThat(conceptRoute.intent()).isEqualTo(TutorIntent.CONCEPT_QA);
        assertThat(conceptRoute.source()).isEqualTo(RouteSource.RULE);
        assertThat(conceptRoute.activeToolGroups()).containsExactly(ToolGroup.GRAPH_EVIDENCE);
        assertThat(conceptRoute.prunedToolCount()).isEqualTo(9);
        assertThat(conceptRoute.requiresPlan()).isFalse();

        // 运行时三态权限引擎对裁剪出的其余 9 个总控工具同步实施 DENY
        ThreeStateToolPermissionMiddleware perm = new ThreeStateToolPermissionMiddleware(
                null, props, Clock.systemUTC(), conceptRoute.activeCoordinatorTools());
        assertThat(perm.evaluateToolName(TutorIntent.TOOL_CALL_GRAPH).getBehavior())
                .isEqualTo(PermissionBehavior.ALLOW);
        assertThat(perm.evaluateToolName(TutorIntent.TOOL_CALL_LEARNER).getBehavior())
                .isEqualTo(PermissionBehavior.DENY);
        assertThat(perm.evaluateToolName(WorkspaceFileTools.TOOL_WRITE_FILE).getBehavior())
                .isEqualTo(PermissionBehavior.DENY);
        assertThat(perm.evaluateToolName(HitlActionType.CREATE_LEARNING_NOTE.toolName()).getBehavior())
                .isEqualTo(PermissionBehavior.DENY);

        IntentRouteDecision docRoute = router.route(new AnswerRequest("帮我生成黑盒测试复习清单.md", QaMode.RANKED), null);
        assertThat(docRoute.intent()).isEqualTo(TutorIntent.DOC_AUTHORING);
        assertThat(docRoute.activeToolGroups()).containsExactlyInAnyOrder(
                ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE);

        IntentRouteDecision txtEditRoute = router.route(new AnswerRequest("将工作区中 test.txt 内容修改为123", QaMode.RANKED), null);
        assertThat(txtEditRoute.intent()).isEqualTo(TutorIntent.DOC_AUTHORING);
        assertThat(txtEditRoute.source()).isEqualTo(RouteSource.RULE);
        assertThat(txtEditRoute.activeToolGroups()).contains(ToolGroup.WORKSPACE_FILE);

        IntentRouteDecision naturalTxtEditRoute = router.route(
                new AnswerRequest("将工作区内文本文件内容修改成mysql的存储引擎", QaMode.RANKED), null);
        assertThat(naturalTxtEditRoute.intent()).isEqualTo(TutorIntent.DOC_AUTHORING);
        assertThat(naturalTxtEditRoute.source()).isEqualTo(RouteSource.RULE);
        assertThat(naturalTxtEditRoute.activeToolGroups()).contains(ToolGroup.WORKSPACE_FILE);

        IntentRouteDecision naturalDocEditRoute = router.route(
                new AnswerRequest("把工作区里的文档内容改成红黑树", QaMode.RANKED), null);
        assertThat(naturalDocEditRoute.intent()).isEqualTo(TutorIntent.DOC_AUTHORING);
        assertThat(naturalDocEditRoute.source()).isEqualTo(RouteSource.RULE);
        assertThat(naturalDocEditRoute.activeToolGroups()).contains(ToolGroup.WORKSPACE_FILE);

        IntentRouteDecision pureMysqlQa = router.route(
                new AnswerRequest("MySQL 存储引擎有哪些？", QaMode.RANKED), null);
        assertThat(pureMysqlQa.intent()).isEqualTo(TutorIntent.CONCEPT_QA);
        assertThat(pureMysqlQa.source()).isEqualTo(RouteSource.RULE);

        IntentRouteDecision hitlRoute = router.route(new AnswerRequest("请把等价类划分要点保存成笔记", QaMode.RANKED), null);
        assertThat(hitlRoute.intent()).isEqualTo(TutorIntent.STUDY_ACTION_HITL);
        assertThat(hitlRoute.activeToolGroups()).contains(ToolGroup.HITL_WRITE, ToolGroup.LEARNER_CONTEXT);
        assertThat(hitlRoute.activeToolGroups()).doesNotContain(ToolGroup.WORKSPACE_FILE);

        IntentRouteDecision compositePlan = router.route(
                new AnswerRequest("结合我的错题与薄弱点掌握度，梳理等价类划分和边界值分析的知识图谱先修关系并生成复习讲义文件", QaMode.RANKED),
                null
        );
        assertThat(compositePlan.intent()).isEqualTo(TutorIntent.DIAGNOSIS_AND_PLAN);
        assertThat(compositePlan.parallelFanout()).isTrue();
        assertThat(compositePlan.requiresPlan()).isTrue();
        assertThat(compositePlan.activeToolGroups()).contains(
                ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE);

        AnswerRequest localFileReq = new AnswerRequest(
                "帮我对照图谱检查笔记漏项并修订", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "sess-2", false, null,
                List.of(new AnswerRequest.LocalFileContextInput("note.md", ".md", "# 需求分析\n待补充...", "abc"))
        );
        IntentRouteDecision localRoute = router.route(localFileReq, null);
        assertThat(localRoute.intent()).isEqualTo(TutorIntent.LOCAL_FILE_INSPECT);
        assertThat(localRoute.activeToolGroups()).contains(ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE);

        assertThat(l2Calls.get()).isZero();
    }

    @Test
    void l2ClassifierUsesConfiguredThinkingHeadroomAndFallsBackCleanly() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getIntentRouter().setL2Timeout(Duration.ofSeconds(4));
        props.getIntentRouter().setL2MaxTokens(512);

        AtomicReference<Duration> seenTimeout = new AtomicReference<>();
        AtomicReference<Integer> seenTokens = new AtomicReference<>();
        HybridTutorIntentRouter l2Router = newRouter(props, (sys, user, timeout, maxTokens) -> {
            seenTimeout.set(timeout);
            seenTokens.set(maxTokens);
            return "<think>先推理学生这句话是否在求助诊断</think>\n```json\n{\"intent\":\"DIAGNOSIS_AND_PLAN\",\"confidence\":0.84,\"requiresPlan\":true,\"reason\":\"需要学情诊断并规划\"}\n```";
        });

        StudentRequestContext budgetCtx = new StudentRequestContext(
                "u1", "Bearer x", "t1", "s1", false, Duration.ofSeconds(40), null);
        IntentRouteDecision l2Res = l2Router.route(new AnswerRequest("最近卡住了，帮我理一下", QaMode.RANKED), budgetCtx);
        assertThat(seenTimeout.get()).isEqualTo(Duration.ofSeconds(4));
        assertThat(seenTokens.get()).isEqualTo(512);
        assertThat(l2Res.source()).isEqualTo(RouteSource.LLM);
        assertThat(l2Res.intent()).isEqualTo(TutorIntent.DIAGNOSIS_AND_PLAN);
        assertThat(l2Res.requiresPlan()).isTrue();

        // L2 超时/异常或残缺 JSON 时必须静默优雅回退
        HybridTutorIntentRouter failingRouter = newRouter(props, (sys, user, timeout, maxTokens) -> {
            throw new IllegalStateException("L2 timeout simulated");
        });
        IntentRouteDecision fallbackRes = failingRouter.route(new AnswerRequest("最近卡住了，帮我理一下", QaMode.RANKED), budgetCtx);
        assertThat(fallbackRes.source()).isEqualTo(RouteSource.FALLBACK);
        assertThat(fallbackRes.intent()).isEqualTo(TutorIntent.CONCEPT_QA);
    }

    @Test
    void disabledRouterPreservesLegacyAllToolsAndNoPlan() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getIntentRouter().setEnabled(false);
        HybridTutorIntentRouter router = newRouter(props, null);

        IntentRouteDecision decision = router.route(new AnswerRequest("/plan 什么是黑盒测试", QaMode.RANKED), null);
        assertThat(decision.source()).isEqualTo(RouteSource.FALLBACK);
        assertThat(decision.prunedToolCount()).isZero();
        assertThat(decision.requiresPlan()).isFalse();
        assertThat(decision.activeToolGroups()).containsExactlyInAnyOrder(ToolGroup.values());
    }
}
