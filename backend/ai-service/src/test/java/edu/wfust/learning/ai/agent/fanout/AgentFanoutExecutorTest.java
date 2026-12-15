package edu.wfust.learning.ai.agent.fanout;

import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentFanoutExecutorTest {

    private AgentFanoutExecutor executor;

    @AfterEach
    void tearDown() throws Exception {
        if (executor != null) {
            executor.destroy();
        }
        MDC.clear();
    }

    @Test
    void executesLearnerAndGraphSubAgentsConcurrentlyWithSharedParallelGroupIdAndTracePropagation() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getFanout().setBranchTimeout(Duration.ofSeconds(5));
        executor = new AgentFanoutExecutor(props);

        assertThat(executor.createParallelToolkitConfig().isParallel()).isTrue();

        CountDownLatch bothStarted = new CountDownLatch(2);
        List<String> observedTraces = new CopyOnWriteArrayList<>();

        Model concurrentLearnerModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                observedTraces.add("L:" + MDC.get(TraceHeaders.MDC_KEY));
                bothStarted.countDown();
                try {
                    assertThat(bothStarted.await(3, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("个人掌握度 0.42，错题集中在边界值。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        Model concurrentGraphModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                observedTraces.add("G:" + MDC.get(TraceHeaders.MDC_KEY));
                bothStarted.countDown();
                try {
                    assertThat(bothStarted.await(3, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("图谱先修依赖：等价类划分 -> 边界值分析。[1]").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        List<Map<String, Object>> emittedSteps = new CopyOnWriteArrayList<>();
        StudentRequestContext reqCtx = new StudentRequestContext(
                "42", "Bearer stu", "trace-fanout-99", "sess-f", false,
                Duration.ofSeconds(10), (ev, payload) -> emittedSteps.add(Map.of("event", ev, "payload", payload)));

        var result = executor.executeParallel(
                reqCtx,
                "结合我的薄弱点分析边界值分析图谱关系",
                List.of(new PythonTriple("等价类划分", "前置", "边界值分析", 0.95, null)),
                () -> ReActAgent.builder()
                        .name("LearnerContextAnalyst")
                        .model(concurrentLearnerModel)
                        .toolkit(new Toolkit(executor.createParallelToolkitConfig()))
                        .maxIters(2)
                        .build(),
                () -> ReActAgent.builder()
                        .name("GraphEvidenceCoach")
                        .model(concurrentGraphModel)
                        .toolkit(new Toolkit(executor.createParallelToolkitConfig()))
                        .maxIters(2)
                        .build()
        );

        assertThat(result.parallelGroupId()).startsWith("fanout-");
        assertThat(result.learnerBranch().success()).isTrue();
        assertThat(result.graphBranch().success()).isTrue();
        assertThat(result.combinedBrief()).contains("边界值").contains("先修依赖");
        assertThat(reqCtx.parallelFanoutUsed()).isTrue();
        assertThat(observedTraces).containsExactlyInAnyOrder("L:trace-fanout-99", "G:trace-fanout-99");

        List<AgentTraceStep> fanoutSteps = reqCtx.traceSteps().stream()
                .filter(s -> "PARALLEL_FANOUT".equals(s.executionMode()))
                .toList();
        assertThat(fanoutSteps).hasSize(2);
        assertThat(fanoutSteps).allSatisfy(step -> {
            assertThat(step.parallelGroupId()).isEqualTo(result.parallelGroupId());
            assertThat(step.wallClockMs()).isNotNull();
        });
    }

    @Test
    void propagatesKnowledge503ImmediatelyAndDegradesLearnerBranchGracefully() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getFanout().setBranchTimeout(Duration.ofSeconds(3));
        executor = new AgentFanoutExecutor(props);

        Model healthyModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("图谱正常结论").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        Model brokenLearnerModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.error(new RuntimeException("learning-service timeout"));
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        StudentRequestContext degradedCtx = new StudentRequestContext(
                "42", "Bearer stu", "t1", "s1", false, Duration.ofSeconds(10), null);
        var degradedRes = executor.executeParallel(
                degradedCtx,
                "综合分析",
                List.of(),
                () -> ReActAgent.builder().name("LearnerContextAnalyst").model(brokenLearnerModel).maxIters(1).build(),
                () -> ReActAgent.builder().name("GraphEvidenceCoach").model(healthyModel).maxIters(1).build()
        );
        assertThat(degradedRes.learnerBranch().degraded()).isTrue();
        assertThat(degradedRes.graphBranch().success()).isTrue();

        // 若 Graph 分支遭遇 Bridge/Nebula 503，必须立即向外抛出 KnowledgeServiceUnavailableException
        StudentRequestContext offlineCtx = new StudentRequestContext(
                "42", "Bearer stu", "t2", "s2", false, Duration.ofSeconds(10), null);
        Model offlineGraphModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                offlineCtx.markKnowledgeUnavailable(new KnowledgeServiceUnavailableException("Bridge down", null));
                return Flux.error(new KnowledgeServiceUnavailableException("Bridge down", null));
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        assertThatThrownBy(() -> executor.executeParallel(
                offlineCtx,
                "综合分析",
                List.of(),
                () -> ReActAgent.builder().name("LearnerContextAnalyst").model(healthyModel).maxIters(1).build(),
                () -> ReActAgent.builder().name("GraphEvidenceCoach").model(offlineGraphModel).maxIters(1).build()
        )).isInstanceOf(KnowledgeServiceUnavailableException.class);
    }
}
