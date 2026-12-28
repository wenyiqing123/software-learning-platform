package edu.wfust.learning.ai.agent;

import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.SystemMessage;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentStateStoreAndCompactionTest {

    @Test
    @SuppressWarnings("unchecked")
    void redisStoreUsesOnlyAclWhitelistCommandsRoundTripsComplexStateAndIsolatesTenants() {
        Map<String, String> backing = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenAnswer(inv -> backing.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            backing.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(redis.delete(anyString())).thenAnswer(inv -> backing.remove(inv.getArgument(0, String.class)) != null);

        AgentScopeProperties.Session sessionProps = new AgentScopeProperties.Session();
        sessionProps.setKeyPrefix("custom-bad-prefix");
        assertThat(sessionProps.getKeyPrefix()).isEqualTo("slp:as:");

        AclSafeRedisAgentStateStore store = new AclSafeRedisAgentStateStore(
                redis, sessionProps, new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 131072, 32));

        ToolUseBlock toolUse = ToolUseBlock.builder()
                .id("tu-1")
                .name("retrieve_course_knowledge_graph")
                .input(Map.of("query", "数据流图"))
                .build();
        AgentState rawState = AgentState.builder()
                .sessionId("tutor:s1")
                .userId("101")
                .summary("[RANKED] 摘要")
                .context(List.of(
                        new SystemMessage(List.of(TextBlock.builder().text("系统内部提示词不应落库").build())),
                        new UserMessage(List.of(
                                TextBlock.builder().text("<untrusted_attachment_content nonce=\"abc\">\n" + "X".repeat(500) + "\n</untrusted_attachment_content>\n请解释数据流图").build(),
                                new ImageBlock(Base64Source.builder().mediaType("image/png").data("iVBORw0KGgoAAAANS").build())
                        )),
                        AssistantMessage.builder().content(List.of(toolUse)).build(),
                        new ToolResultMessage("tu-1", "retrieve_course_knowledge_graph", "{\"answer_json\":\"SECRET\",\"triples\":[]}"),
                        new AssistantMessage("[EVIDENCE_SELECTION_V1] 数据流图由加工与数据流组成。")
                ))
                .build();

        store.save("101", "tutor:s1", "agent_state", rawState);
        // 匿名与跨租户隔离校验：用户 102（或带冒号恶意 sessionId）无法读取 101 的会话
        assertThat(store.exists("101", "tutor:s1")).isTrue();
        assertThat(store.exists("102", "tutor:s1")).isFalse();
        assertThat(store.get("102", "tutor:s1", "agent_state", AgentState.class)).isEmpty();
        assertThat(store.listSessionIds("101")).containsExactly("tutor:s1");

        AgentState loaded = store.get("101", "tutor:s1", "agent_state", AgentState.class).orElseThrow();
        assertThat(loaded.getSummary()).doesNotContain("RANKED");
        assertThat(loaded.getContext()).noneMatch(m -> m.getRole() == MsgRole.SYSTEM);
        String serialized = io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(loaded);
        assertThat(serialized)
                .doesNotContain("系统内部提示词不应落库")
                .doesNotContain("iVBORw0KGgoAAAANS")
                .doesNotContain("SECRET")
                .doesNotContain("EVIDENCE_SELECTION_V1")
                .contains("已省略历史图片附件二进制数据")
                .contains("持久化已折叠")
                .contains("已屏蔽敏感答案字段");
        assertThat(loaded.getContext()).anyMatch(m -> m instanceof AssistantMessage);
        assertThat(loaded.getContext()).anyMatch(m -> m instanceof ToolResultMessage);

        // null / "" / "__anon__" 必须解析为同一匿名桶
        store.save(null, "anon-s1", "memory_messages", List.of(new UserMessage("匿名提问")));
        assertThat(store.getList("", "anon-s1", "memory_messages", Msg.class)).hasSize(1);
        assertThat(store.listSessionIds("__anon__")).contains("anon-s1");

        // 注入含 ':' 的 sessionId 不能撞键
        String k1 = store.stateKey("101", "a:b", "k");
        String k2 = store.stateKey("101:a", "b", "k");
        assertThat(k1).isNotEqualTo(k2).startsWith("slp:as:state:");
        assertThat(backing.keySet()).allSatisfy(key -> assertThat(key).startsWith("slp:as:"));

        store.delete("101", "tutor:s1");
        assertThat(store.exists("101", "tutor:s1")).isFalse();
        assertThat(store.listSessionIds("101")).isEmpty();

        // 严禁调用任何 ACL 白名单之外的 Redis 命令
        verify(redis, never()).hasKey(anyString());
        verify(redis, never()).keys(anyString());
        verify(redis, never()).delete(anyCollection());
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForSet();
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForZSet();
    }

    @Test
    @SuppressWarnings("unchecked")
    void redisStoreEnforcesByteBudgetAndFallsBackSafelyOnRedisFailure() {
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> brokenOps = mock(ValueOperations.class);
        when(brokenRedis.opsForValue()).thenReturn(brokenOps);
        when(brokenOps.get(anyString())).thenThrow(new RedisConnectionFailureException("Redis down"));
        doAnswer(inv -> {
            throw new RedisConnectionFailureException("Redis down");
        }).when(brokenOps).set(anyString(), anyString(), any(Duration.class));

        AgentScopeProperties.Session props = new AgentScopeProperties.Session();
        props.setMaxEntryBytes(4096);
        AclSafeRedisAgentStateStore store = new AclSafeRedisAgentStateStore(
                brokenRedis, props, new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 4096, 16));

        List<Msg> hugeHistory = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            hugeHistory.add(new UserMessage("第" + i + "轮问题：" + "需求分析".repeat(80)));
            hugeHistory.add(new AssistantMessage("第" + i + "轮解答：" + "软件需求".repeat(80)));
        }
        AgentState oversized = AgentState.builder().sessionId("big-1").userId("7").context(hugeHistory).build();

        store.save("7", "big-1", "agent_state", oversized);
        assertThat(store.exists("7", "big-1")).isTrue();
        AgentState restored = store.get("7", "big-1", "agent_state", AgentState.class).orElseThrow();
        assertThat(restored.getContext().size()).isLessThan(hugeHistory.size());
        String json = io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(restored);
        assertThat(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isLessThanOrEqualTo(4096);
    }

    @Test
    void contextCompactionPreservesToolPairsBuildsDeterministicDigestAndAvoidsDuplicateSummary() {
        AgentScopeProperties.Compaction cfg = new AgentScopeProperties.Compaction();
        cfg.setEnabled(true);
        cfg.setMaxMessages(6);
        cfg.setMaxChars(2000);
        cfg.setKeepRecentMessages(4);
        cfg.setMaxSummaryChars(600);
        ContextCompactionMiddleware middleware = new ContextCompactionMiddleware(cfg);

        List<Msg> history = new ArrayList<>();
        history.add(new UserMessage("<untrusted_user_input>\n第一轮：什么是黑盒测试？\n</untrusted_user_input>"));
        history.add(AssistantMessage.builder().content(List.of(
                ToolUseBlock.builder().id("call-1").name("retrieve_course_knowledge_graph").input(Map.of("q", "黑盒测试")).build()
        )).build());
        history.add(new ToolResultMessage("call-1", "retrieve_course_knowledge_graph", "[1] 黑盒测试 — 方法 — 等价类划分"));
        history.add(new AssistantMessage("[RANKED] 黑盒测试聚焦外部规格与边界。此外还关注等价类划分。"));
        history.add(new UserMessage("第二轮：边界值分析怎么选测试点？"));
        history.add(AssistantMessage.builder().content(List.of(
                ToolUseBlock.builder().id("call-2").name("get_student_mastery_map").input(Map.of()).build()
        )).build());
        history.add(new ToolResultMessage("call-2", "get_student_mastery_map", "{\"mastery\":0.6}"));
        history.add(new AssistantMessage("边界值应选取恰好等于、刚刚大于与刚刚小于边界的值。"));

        AgentState state = AgentState.builder().sessionId("s-compact").userId("21").context(history).build();
        AgentExecutionModels.StudentRequestContext reqCtx = new AgentExecutionModels.StudentRequestContext(
                "21", "Bearer stu", "t-compact", "s-compact", false, Duration.ofSeconds(10), null);
        reqCtx.recordWorkspaceFileSummary("黑盒复习讲义.md", "边界值归纳");
        RuntimeContext rc = RuntimeContext.builder()
                .agentState(state)
                .put(AgentExecutionModels.StudentRequestContext.class, reqCtx)
                .build();

        List<Msg> inputMessages = new ArrayList<>();
        inputMessages.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        inputMessages.addAll(history);

        AtomicReference<List<Msg>> forwardedRef = new AtomicReference<>();
        middleware.onReasoning(mock(Agent.class), rc, new ReasoningInput(inputMessages, List.of(), null), input -> {
            forwardedRef.set(input.messages());
            return Flux.<AgentEvent>just(new TextBlockDeltaEvent("r1", "b1", "ok"));
        }).blockLast();

        List<Msg> forwarded = forwardedRef.get();
        assertThat(forwarded).isNotNull();
        assertThat(forwarded.getFirst().getRole()).isEqualTo(MsgRole.SYSTEM);
        assertThat(forwarded.get(1).getTextContent())
                .contains("【前序多轮对话压缩摘要】")
                .contains("什么是黑盒测试")
                .contains("retrieve_course_knowledge_graph")
                .contains("黑盒复习讲义.md")
                .doesNotContain("[RANKED]");

        // 保留尾部绝不能把 TOOL 与前置 ASSISTANT(tool_use) 拆开
        List<Msg> tail = forwarded.subList(2, forwarded.size());
        assertThat(tail.getFirst().getRole()).isEqualTo(MsgRole.USER);
        assertThat(tail.getFirst().getTextContent()).contains("第二轮");
        for (int i = 0; i < tail.size(); i++) {
            if (tail.get(i).getRole() == MsgRole.TOOL) {
                assertThat(i).isGreaterThan(0);
                assertThat(tail.get(i - 1).getRole()).isEqualTo(MsgRole.ASSISTANT);
            }
        }
        assertThat(state.getSummary()).contains("什么是黑盒测试");
        assertThat(state.getContext()).hasSameSizeAs(tail);

        // 下一轮未超阈值直接推理：摘要注入一次且不重复拼接
        List<Msg> secondTurn = new ArrayList<>();
        secondTurn.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        secondTurn.addAll(state.getContext());
        secondTurn.add(new UserMessage("第三轮：继续追问"));
        secondTurn.add(new AssistantMessage("第三轮回复"));
        // keep under maxMessages (2+1+1 = 4 messages <= 6)
        List<Msg> thirdTurn = new ArrayList<>();
        thirdTurn.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        thirdTurn.addAll(tail.subList(0, 2));
        thirdTurn.add(new UserMessage("第三轮：继续"));

        middleware.onReasoning(mock(Agent.class), rc, new ReasoningInput(thirdTurn, List.of(), null), input -> {
            forwardedRef.set(input.messages());
            return Flux.empty();
        }).blockLast();
        long summaryCount = forwardedRef.get().stream()
                .filter(m -> m.getTextContent() != null && m.getTextContent().contains("【前序多轮对话压缩摘要】"))
                .count();
        assertThat(summaryCount).isEqualTo(1L);
    }

    @Test
    void hysteresisCompactionDropsToLowWatermarkIncludesAnchorSlotsAndReportsObservability() {
        AgentScopeProperties.Compaction cfg = new AgentScopeProperties.Compaction();
        cfg.setEnabled(true);
        cfg.setMaxMessages(10);
        cfg.setMaxChars(1600);
        cfg.setKeepRecentMessages(6);
        cfg.setLowWatermarkRatio(0.5);
        cfg.setMaxSummaryChars(1200);
        AgentObservabilityStore obs = new AgentObservabilityStore();
        ContextCompactionMiddleware middleware = new ContextCompactionMiddleware(cfg, obs, null, null);

        List<Msg> history = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            history.add(new UserMessage("第" + i + "轮：请详细解释数据流图中加工命名规范与子图父图数据平衡检查方法第" + i + "问，并说明在需求规格说明书里如何避免歧义描述。"));
            history.add(new AssistantMessage("第" + i + "轮结论：加工使用动宾短语命名，数据流使用名词短语，父图与子图的输入输出流必须在名称和数量上保持严格一致，否则会导致需求建模失真。" + i + "。"));
        }
        AgentState state = AgentState.builder().sessionId("s-hyst").userId("31").context(history).build();
        AgentExecutionModels.StudentRequestContext reqCtx = new AgentExecutionModels.StudentRequestContext(
                "31", "Bearer stu", "t-hyst", "s-hyst", false, Duration.ofSeconds(10), null);
        reqCtx.recordKnowledge(new edu.wfust.learning.ai.client.PythonKnowledgeResponse(
                "数据流图",
                List.of(
                        new edu.wfust.learning.ai.client.PythonEntity("数据流图", "数据流图", "kg", 0.95),
                        new edu.wfust.learning.ai.client.PythonEntity("加工", "加工", "kg", 0.9)
                ),
                List.of(), "", true, "tpl"));
        RuntimeContext rc = RuntimeContext.builder()
                .agentState(state)
                .put(AgentExecutionModels.StudentRequestContext.class, reqCtx)
                .build();

        List<Msg> firstInput = new ArrayList<>();
        firstInput.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        firstInput.addAll(history);

        AtomicReference<List<Msg>> forwardedRef = new AtomicReference<>();
        middleware.onReasoning(mock(Agent.class), rc, new ReasoningInput(firstInput, List.of(), null), input -> {
            forwardedRef.set(input.messages());
            return Flux.empty();
        }).blockLast();

        // 12 > 10 触发压缩，低水位 floor(10*0.5)=5，按 USER 边界对齐后保留尾部不超过 6 条（第4/5/6轮或第5/6轮）
        assertThat(state.getContext().size()).isLessThanOrEqualTo(6);
        assertThat(state.getSummary())
                .contains("非权威课程证据")
                .contains("涉及知识点：")
                .contains("数据流图");

        var metrics1 = obs.getOverview(10).runtimeResilience().contextCompaction();
        assertThat(metrics1.triggeredCount()).isEqualTo(1L);
        assertThat(metrics1.droppedMessagesTotal()).isGreaterThanOrEqualTo(6L);
        assertThat(metrics1.charsBeforeTotal()).isGreaterThan(metrics1.charsAfterTotal());

        // 再追加 2 条消息，若仍 <= maxMessages 且 <= maxChars，绝不能抖动再次触发压缩
        List<Msg> secondInput = new ArrayList<>();
        secondInput.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        secondInput.addAll(state.getContext());
        secondInput.add(new UserMessage("追加提问"));
        secondInput.add(new AssistantMessage("追加回复。"));
        middleware.onReasoning(mock(Agent.class), rc, new ReasoningInput(secondInput, List.of(), null), input -> {
            forwardedRef.set(input.messages());
            return Flux.empty();
        }).blockLast();

        var metrics2 = obs.getOverview(10).runtimeResilience().contextCompaction();
        assertThat(metrics2.triggeredCount()).isEqualTo(1L);
    }

    @Test
    void asyncSemanticRefinementUpdatesSummaryWithoutBlockingTtftGuardsStaleOverwriteAndFallsBackOnError() throws Exception {
        AgentScopeProperties.Compaction cfg = new AgentScopeProperties.Compaction();
        cfg.setEnabled(true);
        cfg.setMaxMessages(4);
        cfg.setMaxChars(1000);
        cfg.setKeepRecentMessages(2);
        cfg.setLowWatermarkRatio(0.5);
        cfg.setMaxSummaryChars(900);
        cfg.setAsyncLlmSummaryEnabled(true);
        cfg.setLlmSummaryMaxTokens(256);
        cfg.setLlmSummaryTimeoutMs(5000);

        AgentObservabilityStore obs = new AgentObservabilityStore();
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 65536, 32);
        java.util.concurrent.CountDownLatch releaseLlm = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch asyncStarted = new java.util.concurrent.CountDownLatch(1);

        ContextSummaryRefiner refiner = new ContextSummaryRefiner((userPrompt, systemPrompt, maxTokens) -> {
            asyncStarted.countDown();
            try {
                releaseLlm.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return "- 学生已辨析黑盒与白盒测试的输入依据差异";
        });
        ContextCompactionMiddleware middleware = new ContextCompactionMiddleware(cfg, obs, refiner, stateStore);

        List<Msg> history = List.of(
                new UserMessage("第一轮：黑盒测试看代码吗？"),
                new AssistantMessage("不看代码，只看外部规格与需求。"),
                new UserMessage("第二轮：白盒测试关注什么？"),
                new AssistantMessage("白盒关注内部控制流与路径覆盖。"),
                new UserMessage("第三轮：请结合我的易混点继续练习"),
                new AssistantMessage("好的，先来一道等价类划分题。")
        );
        AgentState state = AgentState.builder().sessionId("tutor:99").userId("42").context(history).build();
        stateStore.save("42", "tutor:99", HitlProposalService.AGENT_STATE_KEY, state);
        AgentExecutionModels.StudentRequestContext reqCtx = new AgentExecutionModels.StudentRequestContext(
                "42", "Bearer stu", "t-async", "99", false, Duration.ofSeconds(10), null);
        RuntimeContext rc = RuntimeContext.builder()
                .agentState(state)
                .put(AgentExecutionModels.StudentRequestContext.class, reqCtx)
                .build();

        List<Msg> inputMessages = new ArrayList<>();
        inputMessages.add(new SystemMessage(List.of(TextBlock.builder().text("系统提示词").build())));
        inputMessages.addAll(history);

        // 同步推理必须立刻放行（此时 LLM latch 仍未释放，证明绝不阻塞 TTFT）
        long t0 = System.nanoTime();
        middleware.onReasoning(mock(Agent.class), rc, new ReasoningInput(inputMessages, List.of(), null), input -> Flux.empty()).blockLast();
        long syncElapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertThat(syncElapsedMs).isLessThan(1500L);
        assertThat(state.getSummary()).contains("黑盒测试");

        assertThat(asyncStarted.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        // 同步将规则摘要落入 stateStore 模拟主请求完成后状态持久化
        stateStore.save("42", "tutor:99", HitlProposalService.AGENT_STATE_KEY, state);
        releaseLlm.countDown();

        long deadline = System.currentTimeMillis() + 3000L;
        while (System.currentTimeMillis() < deadline
                && obs.getOverview(10).runtimeResilience().contextCompaction().asyncSuccesses() == 0L) {
            Thread.sleep(25L);
        }
        AgentState updated = stateStore.get("42", "tutor:99", HitlProposalService.AGENT_STATE_KEY, AgentState.class).orElseThrow();
        assertThat(updated.getSummary())
                .contains("语义摘要：")
                .contains("学生已辨析黑盒与白盒测试的输入依据差异")
                .contains("非权威课程证据");
        assertThat(obs.getOverview(10).runtimeResilience().contextCompaction().asyncRuns()).isEqualTo(1L);
        assertThat(obs.getOverview(10).runtimeResilience().contextCompaction().asyncSuccesses()).isEqualTo(1L);

        // 异常失败场景：安静降级并计入 asyncFallbacks
        ContextSummaryRefiner failingRefiner = new ContextSummaryRefiner((u, s, m) -> {
            throw new RuntimeException("LLM timeout");
        });
        ContextCompactionMiddleware failingMiddleware = new ContextCompactionMiddleware(cfg, obs, failingRefiner, stateStore);
        AgentState state2 = AgentState.builder().sessionId("tutor:100").userId("42").context(history).build();
        stateStore.save("42", "tutor:100", HitlProposalService.AGENT_STATE_KEY, state2);
        AgentExecutionModels.StudentRequestContext reqCtx2 = new AgentExecutionModels.StudentRequestContext(
                "42", "Bearer stu", "t-async-2", "100", false, Duration.ofSeconds(10), null);
        RuntimeContext rc2 = RuntimeContext.builder()
                .agentState(state2)
                .put(AgentExecutionModels.StudentRequestContext.class, reqCtx2)
                .build();
        failingMiddleware.onReasoning(mock(Agent.class), rc2, new ReasoningInput(inputMessages, List.of(), null), input -> Flux.empty()).blockLast();

        long failDeadline = System.currentTimeMillis() + 3000L;
        while (System.currentTimeMillis() < failDeadline
                && obs.getOverview(10).runtimeResilience().contextCompaction().asyncFallbacks() == 0L) {
            Thread.sleep(25L);
        }
        assertThat(obs.getOverview(10).runtimeResilience().contextCompaction().asyncFallbacks()).isEqualTo(1L);
        assertThat(state2.getSummary()).contains("黑盒测试");

        // CAS 防覆盖与已删会话不复活校验
        BoundedInMemoryAgentStateStore casStore = new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 65536, 32);
        AgentState deletedState = AgentState.builder().sessionId("tutor:del").userId("42").summary("旧规则摘要").build();
        casStore.save("42", "tutor:del", HitlProposalService.AGENT_STATE_KEY, deletedState);
        java.util.concurrent.CountDownLatch deleteGate = new java.util.concurrent.CountDownLatch(1);
        ContextSummaryRefiner casRefiner = new ContextSummaryRefiner((u, s, m) -> {
            try {
                deleteGate.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return "- 不应复活已删除会话";
        });
        casRefiner.refineAsync("42", "tutor:del", "旧规则摘要", "学生：测试", 256, 5000, 900, casStore, obs);
        casStore.delete("42", "tutor:del");
        deleteGate.countDown();
        Thread.sleep(150L);
        assertThat(casStore.get("42", "tutor:del", HitlProposalService.AGENT_STATE_KEY, AgentState.class)).isEmpty();
    }
}
