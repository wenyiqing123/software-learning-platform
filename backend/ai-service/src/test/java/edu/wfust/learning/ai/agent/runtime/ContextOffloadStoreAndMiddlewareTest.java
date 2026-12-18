package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.ContextCompactionMiddleware;
import edu.wfust.learning.ai.agent.ToolOutputBoundMiddleware;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore.OffloadReadResult;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore.OffloadReceipt;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import reactor.core.publisher.Flux;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ContextOffloadStoreAndMiddlewareTest {

    @TempDir
    Path tempDir;

    @Test
    void enforcesAclSafeRedisSingleKeyOperationsScrubbingAndTenantIsolation() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getSession().setMaxEntryBytes(32768);
        props.getWorkspace().setBaseDir(tempDir.toString());

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        AtomicReference<String> storedKey = new AtomicReference<>();
        AtomicReference<String> storedJson = new AtomicReference<>();
        org.mockito.Mockito.doAnswer(inv -> {
            storedKey.set(inv.getArgument(0));
            storedJson.set(inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.get(anyString())).thenAnswer(inv ->
                inv.getArgument(0).equals(storedKey.get()) ? storedJson.get() : null);

        AclSafeRedisContextOffloadStore store = new AclSafeRedisContextOffloadStore(redis, props);
        String sensitiveRaw = "[EVIDENCE_SELECTION_V1] [RANKED] \"answer_json\":\"SECRET_B\"；"
                + "正文学情列表：" + "软件测试边界值与等价类划分分析。".repeat(30);

        OffloadReceipt receipt = store.offload("101", "sess-A", "get_wrong_book_summary", sensitiveRaw);
        assertThat(receipt.storageBackend()).isEqualTo("redis");
        assertThat(storedKey.get()).startsWith("slp:as:offload:101:sess-A:");
        assertThat(storedJson.get())
                .doesNotContain("[EVIDENCE_SELECTION_V1]")
                .doesNotContain("[RANKED]")
                .doesNotContain("SECRET_B");

        // 严禁任何 Redis 非白名单命令
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForSet();
        verify(redis, never()).opsForZSet();
        verify(redis, never()).hasKey(anyString());
        verify(redis, never()).keys(anyString());
        verify(valueOps, never()).multiGet(any());
        verify(valueOps, never()).increment(anyString());

        // 同账号同会话可读分页
        Optional<OffloadReadResult> page1 = store.readSlice("101", "sess-A", receipt.artifactId(), 0, 120);
        assertThat(page1).isPresent();
        assertThat(page1.get().hasMore()).isTrue();
        assertThat(page1.get().content()).doesNotContain("[EVIDENCE_SELECTION_V1]").doesNotContain("SECRET_B");

        // 跨账号与跨会话严格隔离，路径穿越 ID 一律拒绝
        assertThat(store.readSlice("102", "sess-A", receipt.artifactId(), 0, 120)).isEmpty();
        assertThat(store.readSlice("101", "sess-B", receipt.artifactId(), 0, 120)).isEmpty();
        assertThat(store.readSlice("101", "sess-A", "../secret", 0, 120)).isEmpty();
    }

    @Test
    void overflowsToIsolatedDiskAndDegradesWhenRedisUnavailable() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getSession().setMaxEntryBytes(4096); // 低于载荷大小，触发安全磁盘溢出
        props.getRuntime().setOffloadMaxChars(65536);
        props.getWorkspace().setBaseDir(tempDir.toString());

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        AtomicReference<String> ptrJson = new AtomicReference<>();
        AtomicReference<String> ptrKey = new AtomicReference<>();
        org.mockito.Mockito.doAnswer(inv -> {
            ptrKey.set(inv.getArgument(0));
            ptrJson.set(inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.get(anyString())).thenAnswer(inv ->
                inv.getArgument(0).equals(ptrKey.get()) ? ptrJson.get() : null);

        AclSafeRedisContextOffloadStore store = new AclSafeRedisContextOffloadStore(redis, props);
        String largeText = "COURSE_ROW_DATA_".repeat(400); // > 4KB
        OffloadReceipt receipt = store.offload("201", "sess-big", "get_student_mastery_map", largeText);

        assertThat(receipt.storageBackend()).isEqualTo("redis+disk");
        assertThat(ptrJson.get()).contains("diskFilename").doesNotContain("COURSE_ROW_DATA_");

        Optional<OffloadReadResult> readBack = store.readSlice("201", "sess-big", receipt.artifactId(), 100, 300);
        assertThat(readBack).isPresent();
        assertThat(readBack.get().content()).contains("COURSE_ROW_DATA_");
        assertThat(store.readSlice("202", "sess-big", receipt.artifactId(), 0, 200)).isEmpty();

        // Redis 异常时降级有界内存
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> brokenOps = mock(ValueOperations.class);
        when(broken.opsForValue()).thenReturn(brokenOps);
        when(brokenOps.get(any())).thenThrow(new RuntimeException("NOPERM"));
        org.mockito.Mockito.doThrow(new RuntimeException("NOPERM"))
                .when(brokenOps).set(anyString(), anyString(), any(Duration.class));

        AclSafeRedisContextOffloadStore fallback = new AclSafeRedisContextOffloadStore(broken, props);
        OffloadReceipt fbReceipt = fallback.offload("301", "s3", "retrieve_course_knowledge_graph", "A".repeat(800));
        assertThat(fbReceipt.storageBackend()).isEqualTo("memory");
        assertThat(fallback.readSlice("301", "s3", fbReceipt.artifactId(), 0, 200)).isPresent();
        verify(valueOps, never()).increment(argThat(s -> true));
    }

    @Test
    void offloadsLargeToolMessagesHidesReadSchemaWhenEmptyAndPreservesInCompactionSummary() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        props.getRuntime().setOffloadEnabled(true);
        props.getRuntime().setOffloadThresholdChars(300);
        props.getRuntime().setOffloadPreviewChars(120);
        props.getWorkspace().setBaseDir(tempDir.toString());

        ContextOffloadStore offloadStore = new AclSafeRedisContextOffloadStore(null, props);
        AgentObservabilityStore obs = new AgentObservabilityStore();
        ToolOutputBoundMiddleware boundMw = new ToolOutputBoundMiddleware(
                500, offloadStore, props.getRuntime(), obs);

        StudentRequestContext reqCtx = new StudentRequestContext(
                "501", "Bearer t", "tr-off", "sess-off", false, Duration.ofSeconds(30), null);
        reqCtx.setObservabilityStore(obs);
        AgentState state = AgentState.builder().userId("501").sessionId("sess-off").build();
        RuntimeContext rc = RuntimeContext.builder()
                .userId("501").sessionId("sess-off").agentState(state).put(StudentRequestContext.class, reqCtx).build();

        ToolSchema graphSchema = ToolSchema.builder().name("call_graph_evidence_coach").description("g").build();
        ToolSchema offloadReadSchema = ToolSchema.builder().name(ContextOffloadTools.TOOL_READ_OFFLOADED).description("r").build();

        // 1. 尚无卸载记录时，read_offloaded_context 从 ReasoningInput.tools() 中自动隐藏
        AtomicReference<ReasoningInput> seenBeforeOffload = new AtomicReference<>();
        boundMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("hi").build()),
                List.of(graphSchema, offloadReadSchema),
                GenerateOptions.builder().build()),
                in -> {
                    seenBeforeOffload.set(in);
                    return Flux.empty();
                }).collectList().block();
        assertThat(seenBeforeOffload.get().tools()).extracting(ToolSchema::getName)
                .containsExactly("call_graph_evidence_coach");

        // 2. 超长工具消息经过 onReasoning 自动无损卸载至冷外存，并动态暴露 read_offloaded_context
        String bigPayload = "知识点细节段：".repeat(60);
        Msg bigToolMsg = new ToolResultMessage(List.of(
                ToolResultBlock.text(bigPayload)
                        .withIdAndName("call-big-1", "retrieve_course_knowledge_graph")
                        .withState(ToolResultState.SUCCESS)
        ));
        AtomicReference<ReasoningInput> seenAfterOffload = new AtomicReference<>();
        boundMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("hi").build(), bigToolMsg),
                List.of(graphSchema, offloadReadSchema),
                GenerateOptions.builder().build()),
                in -> {
                    seenAfterOffload.set(in);
                    return Flux.empty();
                }).collectList().block();

        assertThat(reqCtx.offloadedArtifactIds()).hasSize(1);
        String artifactId = reqCtx.offloadedArtifactIds().getFirst();
        ToolResultBlock rebuiltBlock = seenAfterOffload.get().messages().get(1)
                .getContentBlocks(ToolResultBlock.class).getFirst();
        String compactedToolText = ((TextBlock) rebuiltBlock.getOutput().getFirst()).getText();
        assertThat(compactedToolText)
                .contains("[冷外存卸载通知]")
                .contains(artifactId);
        assertThat(seenAfterOffload.get().tools()).extracting(ToolSchema::getName)
                .containsExactly("call_graph_evidence_coach", ContextOffloadTools.TOOL_READ_OFFLOADED);

        // 3. 通过 ContextOffloadTools 按需分页读回原文
        ContextOffloadTools tools = new ContextOffloadTools(offloadStore, props);
        String sliceText = tools.readOffloadedContext(artifactId, 0, 220, reqCtx);
        assertThat(sliceText).contains("range=0..220/").contains("知识点细节段");
        StudentRequestContext otherStudentCtx = new StudentRequestContext(
                "999", "Bearer x", "tr-o", "sess-off", false, Duration.ofSeconds(30), null);
        assertThat(tools.readOffloadedContext(artifactId, 0, 220, otherStudentCtx))
                .contains("未找到冷外存工件");

        // 4. ContextCompactionMiddleware 在温摘要保留 offloadedArtifactIds 指针
        AgentScopeProperties.Compaction compProps = new AgentScopeProperties.Compaction();
        compProps.setEnabled(true);
        compProps.setMaxMessages(4);
        compProps.setKeepRecentMessages(2);
        ContextCompactionMiddleware compactionMw = new ContextCompactionMiddleware(compProps);
        for (int i = 0; i < 6; i++) {
            state.contextMutable().add(UserMessage.builder().textContent("问题 " + i).build());
            state.contextMutable().add(AssistantMessage.builder().content(List.of(TextBlock.builder().text("回答 " + i).build())).build());
        }
        compactionMw.onReasoning(null, rc, new ReasoningInput(
                state.getContext(), List.of(), GenerateOptions.builder().build()),
                in -> Flux.empty()).collectList().block();
        assertThat(state.getSummary()).contains(artifactId);
        assertThat(obs.getOverview(10).runtimeResilience().contextOffload().offloadCount()).isEqualTo(1L);
        assertThat(obs.getOverview(10).runtimeResilience().contextOffload().offloadReadCount()).isEqualTo(1L);
    }
}
