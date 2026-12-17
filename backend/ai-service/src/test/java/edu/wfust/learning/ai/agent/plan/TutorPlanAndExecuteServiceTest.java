package edu.wfust.learning.ai.agent.plan;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanStep;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntent.ToolGroup;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TutorPlanAndExecuteServiceTest {

    private static IntentRouteDecision routeFor(
            TutorIntent intent,
            Set<ToolGroup> groups,
            boolean parallelFanout,
            boolean requiresPlan,
            boolean explicitPlan
    ) {
        Set<String> activeTools = TutorIntent.expandTools(groups);
        Set<String> prunedTools = TutorIntent.computePrunedTools(activeTools);
        return new IntentRouteDecision(
                intent,
                explicitPlan ? RouteSource.EXPLICIT : RouteSource.RULE,
                0.92,
                "test-route",
                groups,
                activeTools,
                prunedTools,
                prunedTools.size(),
                TutorIntent.ALL_COORDINATOR_TOOLS.size(),
                parallelFanout,
                requiresPlan,
                explicitPlan,
                false
        );
    }

    private static ReActAgent staticAgent(String name, String text) {
        Model m = new Model() {
            @Override
            public Flux<ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<ToolSchema> tools,
                    GenerateOptions options
            ) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text(text).build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-" + name;
            }
        };
        return ReActAgent.builder().name(name).sysPrompt("test").model(m).maxIters(1).build();
    }

    @Test
    void buildsDeterministicRulePlanAndRunsFanoutWithoutExtraLlmCall() {
        AgentScopeProperties props = new AgentScopeProperties();
        AgentFanoutExecutor fanout = new AgentFanoutExecutor(props);
        AtomicInteger llmPlannerCalls = new AtomicInteger();
        TutorPlanAndExecuteService service = new TutorPlanAndExecuteService(
                props, fanout, new ObjectMapper(), (s, u, t, m) -> {
            llmPlannerCalls.incrementAndGet();
            return "{}";
        });

        try {
            List<String> emittedEvents = new CopyOnWriteArrayList<>();
            StudentRequestContext reqCtx = new StudentRequestContext(
                    "8", "Bearer jwt", "trace-p1", "sess-1", false, Duration.ofSeconds(40),
                    (event, data) -> emittedEvents.add(event)
            );
            IntentRouteDecision route = routeFor(
                    TutorIntent.DIAGNOSIS_AND_PLAN,
                    Set.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE),
                    true, true, false
            );
            AnswerRequest req = new AnswerRequest("结合我的错题和图谱先修路径生成复习讲义", QaMode.RANKED);

            ExecutionPlanView created = service.createAndInitPlan(req, route, reqCtx);
            assertThat(created).isNotNull();
            assertThat(created.plannerSource()).isEqualTo("RULE");
            assertThat(created.strategy()).isEqualTo("PARALLEL_FANOUT_PLUS_DOC");
            assertThat(created.steps()).extracting(ExecutionPlanStep::targetGroup)
                    .containsExactly(
                            TutorPlanModels.TARGET_FANOUT_DUAL,
                            TutorPlanModels.TARGET_WORKSPACE_FILE,
                            TutorPlanModels.TARGET_SYNTHESIZE
                    );
            assertThat(emittedEvents).contains("plan_created");
            assertThat(llmPlannerCalls.get()).isZero();

            var gather = service.executePlanGatheringSync(
                    req, route, reqCtx, List.of(),
                    () -> staticAgent("LearnerContextAnalyst", "掌握度 68%，错题集中在边界值"),
                    () -> staticAgent("GraphEvidenceCoach", "先修路径为 等价类划分 -> 边界值分析")
            );
            assertThat(gather.fanoutResult()).isNotNull();
            assertThat(gather.coordinatorPromptSuffix()).contains("PARALLEL_FANOUT_PLUS_DOC");

            ExecutionPlanView midSnapshot = reqCtx.snapshotExecutionPlan();
            assertThat(midSnapshot.steps().getFirst().status()).isEqualTo(TutorPlanModels.STATUS_COMPLETED);
            assertThat(midSnapshot.steps().get(1).status()).isEqualTo(TutorPlanModels.STATUS_PENDING);

            reqCtx.settleRemainingPlanSteps(true, null);
            ExecutionPlanView finalSnapshot = reqCtx.snapshotExecutionPlan();
            assertThat(finalSnapshot.status()).isEqualTo("COMPLETED");
            assertThat(finalSnapshot.steps()).allSatisfy(step ->
                    assertThat(step.status()).isNotIn(TutorPlanModels.STATUS_PENDING, TutorPlanModels.STATUS_RUNNING));
            assertThat(finalSnapshot.steps().get(1).status()).isEqualTo(TutorPlanModels.STATUS_SKIPPED);
            assertThat(finalSnapshot.steps().get(2).status()).isEqualTo(TutorPlanModels.STATUS_COMPLETED);
        } finally {
            fanout.destroy();
        }
    }

    @Test
    void llmPlannerHonorsThinkingMaxTokensFiltersTargetsAndFallsBackOnError() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getPlanner().setPlannerTimeout(Duration.ofSeconds(5));
        props.getPlanner().setPlannerMaxTokens(1024);

        AtomicReference<Duration> seenTimeout = new AtomicReference<>();
        AtomicReference<Integer> seenMaxTokens = new AtomicReference<>();
        TutorPlanAndExecuteService llmService = new TutorPlanAndExecuteService(
                props, null, new ObjectMapper(), (sys, user, timeout, maxTokens) -> {
            seenTimeout.set(timeout);
            seenMaxTokens.set(maxTokens);
            return """
                    <think>思考步骤拆分</think>
                    ```json
                    {"strategy":"CUSTOM_STUDY","steps":[
                      {"title":"核查薄弱点","targetGroup":"LEARNER_CONTEXT","objective":"查掌握度"},
                      {"title":"未授权工具域","targetGroup":"UNKNOWN_TARGET","objective":"应被过滤"},
                      {"title":"生成复习提纲","targetGroup":"WORKSPACE_FILE","objective":"写讲义"}
                    ]}
                    ```
                    """;
        });

        StudentRequestContext reqCtx = new StudentRequestContext(
                "8", "Bearer jwt", "trace-p2", "sess-2", false, Duration.ofSeconds(40), null);
        IntentRouteDecision explicitPlanRoute = routeFor(
                TutorIntent.DIAGNOSIS_AND_PLAN,
                Set.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE),
                false, true, true
        );
        ExecutionPlanView llmPlan = llmService.createAndInitPlan(
                new AnswerRequest("/plan 制定四级备考计划并生成提纲", QaMode.RANKED), explicitPlanRoute, reqCtx);
        assertThat(seenTimeout.get()).isEqualTo(Duration.ofSeconds(5));
        assertThat(seenMaxTokens.get()).isEqualTo(1024);
        assertThat(llmPlan.plannerSource()).isEqualTo("LLM");
        assertThat(llmPlan.strategy()).isEqualTo("CUSTOM_STUDY");
        assertThat(llmPlan.steps()).extracting(ExecutionPlanStep::targetGroup)
                .containsExactly(
                        TutorPlanModels.TARGET_LEARNER_CONTEXT,
                        TutorPlanModels.TARGET_WORKSPACE_FILE,
                        TutorPlanModels.TARGET_SYNTHESIZE
                );

        TutorPlanAndExecuteService brokenLlmService = new TutorPlanAndExecuteService(
                props, null, new ObjectMapper(), (sys, user, timeout, maxTokens) -> {
            throw new RuntimeException("Planner timeout");
        });
        ExecutionPlanView fallbackPlan = brokenLlmService.createAndInitPlan(
                new AnswerRequest("/plan 制定复习计划", QaMode.RANKED), explicitPlanRoute, reqCtx);
        assertThat(fallbackPlan.plannerSource()).isEqualTo("RULE");
        assertThat(fallbackPlan.steps()).isNotEmpty();
        assertThat(fallbackPlan.steps().getLast().targetGroup()).isEqualTo(TutorPlanModels.TARGET_SYNTHESIZE);
    }

    @Test
    void propagatesKnowledgeServiceUnavailableAndMarksPlanFailed() {
        AgentScopeProperties props = new AgentScopeProperties();
        AgentFanoutExecutor fanout = new AgentFanoutExecutor(props);
        TutorPlanAndExecuteService service = new TutorPlanAndExecuteService(props, fanout, new ObjectMapper(), null);
        try {
            StudentRequestContext reqCtx = new StudentRequestContext(
                    "8", "Bearer jwt", "trace-503", "sess-503", false, Duration.ofSeconds(30), null);
            IntentRouteDecision route = routeFor(
                    TutorIntent.DIAGNOSIS_AND_PLAN,
                    Set.of(ToolGroup.LEARNER_CONTEXT, ToolGroup.GRAPH_EVIDENCE, ToolGroup.WORKSPACE_FILE),
                    true, true, false
            );
            AnswerRequest req = new AnswerRequest("结合我的错题与图谱先修路径生成讲义", QaMode.RANKED);
            service.createAndInitPlan(req, route, reqCtx);

            assertThatThrownBy(() -> service.executePlanGatheringSync(
                    req, route, reqCtx, List.of(),
                    () -> staticAgent("LearnerContextAnalyst", "ok"),
                    () -> {
                        reqCtx.markKnowledgeUnavailable(new KnowledgeServiceUnavailableException("Bridge 离线", null));
                        return staticAgent("GraphEvidenceCoach", "unavailable");
                    }
            )).isInstanceOf(KnowledgeServiceUnavailableException.class);

            ExecutionPlanView settled = reqCtx.snapshotExecutionPlan();
            assertThat(settled.status()).isEqualTo("FAILED");
            assertThat(settled.steps()).allSatisfy(step ->
                    assertThat(step.status()).isEqualTo(TutorPlanModels.STATUS_FAILED));
        } finally {
            fanout.destroy();
        }
    }
}
