package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.HitlProposalModels.ApproveHitlRequest;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlDecisionResponse;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalStatus;
import edu.wfust.learning.ai.agent.HitlProposalModels.RejectHitlRequest;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HitlProposalStoreAndServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void aclSafeRedisProposalStoreUsesWhitelistCommandsSupportsAtomicLockAndDegradesSafely() {
        Map<String, String> backing = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> backing.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            backing.put(inv.getArgument(0, String.class), inv.getArgument(1, String.class));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenAnswer(inv -> {
            String key = inv.getArgument(0, String.class);
            String val = inv.getArgument(1, String.class);
            return backing.putIfAbsent(key, val) == null;
        });
        when(redis.delete(anyString())).thenAnswer(inv -> backing.remove(inv.getArgument(0, String.class)) != null);

        AgentScopeProperties props = new AgentScopeProperties();
        AclSafeRedisHitlProposalStore store = new AclSafeRedisHitlProposalStore(
                redis, props.getSession(), props.getHitl(), new BoundedInMemoryHitlProposalStore());

        HitlProposal p = noteProposal("hitl_redis_001", "42", "sess-r",
                System.currentTimeMillis(), System.currentTimeMillis() + 900_000L);
        store.save(p);

        assertThat(store.findById("hitl_redis_001")).isPresent();
        assertThat(store.listByStudent("42", "sess-r")).hasSize(1);
        assertThat(store.listByStudent("42", "other-sess")).isEmpty();
        assertThat(store.listByStudent("99", null)).isEmpty();
        assertThat(backing.keySet()).allSatisfy(k -> assertThat(k).startsWith("slp:as:hitl:"));

        // SET NX EX 并发锁只允许一个持有者成功
        assertThat(store.tryAcquireExecutionLock("hitl_redis_001", "tok-1", Duration.ofSeconds(15))).isTrue();
        assertThat(store.tryAcquireExecutionLock("hitl_redis_001", "tok-2", Duration.ofSeconds(15))).isFalse();
        // 非持有者不能释放他人锁
        store.releaseExecutionLock("hitl_redis_001", "tok-2");
        assertThat(store.tryAcquireExecutionLock("hitl_redis_001", "tok-3", Duration.ofSeconds(15))).isFalse();
        store.releaseExecutionLock("hitl_redis_001", "tok-1");
        assertThat(store.tryAcquireExecutionLock("hitl_redis_001", "tok-3", Duration.ofSeconds(15))).isTrue();

        verify(redis, never()).hasKey(anyString());
        verify(redis, never()).keys(anyString());
        verify(redis, never()).delete(anyCollection());

        // Redis 异常时安全降级到内存存储
        when(ops.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(store.findById("hitl_redis_001")).isPresent();
    }

    @Test
    void learningWriteClientExecutesAllFourActionsWithJwtTraceAndIdempotencyKey() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://learning-service:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningWriteClient client = new LearningWriteClient(builder.build(), json);

        // 先完整注册 4 次写操作的 Mock 期望
        server.expect(requestTo("http://learning-service:8081/api/learning/notes"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer stu-jwt"))
                .andExpect(header(TraceHeaders.REQUEST_ID, "trace-w-1"))
                .andExpect(header("X-Idempotency-Key", "hitl_note_1"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"knowledgePointId\":12")))
                .andRespond(withSuccess("{\"id\":301,\"title\":\"DFD 命名\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://learning-service:8081/api/flashcards/12/queue"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Idempotency-Key", "hitl_fc_1"))
                .andRespond(withSuccess("{\"knowledgePointId\":12,\"name\":\"数据流图\",\"due\":true}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://learning-service:8081/api/study-plans/today/items"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Idempotency-Key", "hitl_plan_1"))
                .andRespond(withSuccess("{\"task\":{\"id\":77,\"title\":\"数据流图专项练习\"},\"alreadyExists\":false}", MediaType.APPLICATION_JSON));

        server.expect(requestTo("http://learning-service:8081/api/spaced-reviews/35/prioritize"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Idempotency-Key", "hitl_rev_1"))
                .andRespond(withSuccess("{\"wrongQuestionId\":35,\"questionId\":51,\"state\":\"ACTIVE\",\"dueNow\":true}", MediaType.APPLICATION_JSON));

        // 1. Note
        var noteOut = client.executeApprovedProposal(
                noteProposal("hitl_note_1", "42", "s1", 1000L, 900_000L),
                Map.of("knowledgePointId", 12L, "title", "DFD 命名", "content", "使用动宾短语"),
                "Bearer stu-jwt", "trace-w-1");
        assertThat(noteOut.resourceId()).isEqualTo(301L);
        assertThat(noteOut.targetPath()).isEqualTo("/notes?knowledgePointId=12");

        // 2. Flashcard
        var fcOut = client.executeApprovedProposal(
                new HitlProposal("hitl_fc_1", "42", "s1", HitlActionType.CREATE_FLASHCARD, "propose_create_flashcard",
                        "加闪卡", "摘要", Map.of("knowledgePointId", 12L), List.of(), HitlProposalStatus.PENDING,
                        1000L, 900_000L, null, null, null, "/flashcards?knowledgePointId=12", null, null),
                Map.of("knowledgePointId", 12L, "knowledgePointName", "数据流图"),
                "Bearer stu-jwt", "trace-w-1");
        assertThat(fcOut.resultSummary()).contains("数据流图");
        assertThat(fcOut.targetPath()).isEqualTo("/flashcards?knowledgePointId=12");

        // 3. Study plan
        var planOut = client.executeApprovedProposal(
                new HitlProposal("hitl_plan_1", "42", "s1", HitlActionType.ADD_STUDY_PLAN_ITEM, "propose_add_study_plan_item",
                        "加计划", "摘要", Map.of("taskType", "PRACTICE", "knowledgePointId", 12L, "minutes", 15),
                        List.of("minutes", "reason"), HitlProposalStatus.PENDING,
                        1000L, 900_000L, null, null, null, "/study-plan", null, null),
                Map.of("taskType", "PRACTICE", "knowledgePointId", 12L, "minutes", 15, "reason", "巩固薄弱点"),
                "Bearer stu-jwt", "trace-w-1");
        assertThat(planOut.resourceId()).isEqualTo(77L);
        assertThat(planOut.targetPath()).isEqualTo("/study-plan");

        // 4. Spaced review
        var revOut = client.executeApprovedProposal(
                new HitlProposal("hitl_rev_1", "42", "s1", HitlActionType.SCHEDULE_WRONG_REVIEW, "propose_schedule_wrong_review",
                        "排复习", "摘要", Map.of("wrongQuestionId", 35L, "knowledgePointName", "等价类划分"),
                        List.of(), HitlProposalStatus.PENDING,
                        1000L, 900_000L, null, null, null, "/review?wrongQuestionId=35", null, null),
                Map.of("wrongQuestionId", 35L, "knowledgePointName", "等价类划分"),
                "Bearer stu-jwt", "trace-w-1");
        assertThat(revOut.resourceId()).isEqualTo(35L);
        assertThat(revOut.targetPath()).isEqualTo("/review?wrongQuestionId=35");

        server.verify();
    }

    @Test
    void serviceEnforcesAtomicStateMachineOwnershipExpiryIdempotencyAndMemoryWriteback() {
        AtomicLong clockMs = new AtomicLong(1_700_000_000_000L);
        Clock mutableClock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(clockMs.get());
            }
        };

        BoundedInMemoryHitlProposalStore proposalStore = new BoundedInMemoryHitlProposalStore(64, mutableClock);
        BoundedInMemoryAgentStateStore agentStateStore = new BoundedInMemoryAgentStateStore();
        AgentScopeProperties props = new AgentScopeProperties();

        RestClient.Builder builder = RestClient.builder().baseUrl("http://learning-service:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningWriteClient writeClient = new LearningWriteClient(builder.build(), json);
        HitlProposalService service = new HitlProposalService(proposalStore, writeClient, agentStateStore, props, mutableClock);

        long now = clockMs.get();
        HitlProposal note = noteProposal("hitl_svc_001", "42", "chat-9", now, now + 900_000L);
        HitlProposal forReject = noteProposal("hitl_svc_002", "42", "chat-9", now, now + 900_000L);
        HitlProposal expiring = noteProposal("hitl_svc_003", "42", "chat-9", now, now + 10_000L);
        HitlProposal retryable = noteProposal("hitl_svc_004", "42", "chat-9", now, now + 900_000L);
        proposalStore.save(note);
        proposalStore.save(forReject);
        proposalStore.save(expiring);
        proposalStore.save(retryable);

        // 1. 跨学生越权审批或拒绝 -> 403
        assertThatThrownBy(() -> service.approve("99", "hitl_svc_001", "Bearer other-jwt", null))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> service.reject("99", "hitl_svc_002", new RejectHitlRequest("窃取")))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));

        // 2. 持锁冲突 -> 409
        assertThat(proposalStore.tryAcquireExecutionLock("hitl_svc_001", "other-holder", Duration.ofSeconds(10))).isTrue();
        assertThatThrownBy(() -> service.approve("42", "hitl_svc_001", "Bearer stu-jwt", null))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.CONFLICT));
        proposalStore.releaseExecutionLock("hitl_svc_001", "other-holder");

        // 提前注册后续所有远程调用期望（MockRestServiceServer 不支持在请求发起后再追加 expect）
        server.expect(requestTo("http://learning-service:8081/api/learning/notes"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(TraceHeaders.REQUEST_ID, "trace-approve-1"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"knowledgePointId\":12")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("微调后的笔记标题")))
                .andRespond(withSuccess("{\"id\":888,\"title\":\"微调后的笔记标题\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://learning-service:8081/api/learning/notes"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo("http://learning-service:8081/api/learning/notes"))
                .andRespond(withSuccess("{\"id\":889,\"title\":\"重试成功\"}", MediaType.APPLICATION_JSON));

        // 3. 安全微调 title/content 后正常确认执行（尝试篡改 knowledgePointId 被忽略），结果回写 AgentStateStore
        MDC.put(TraceHeaders.MDC_KEY, "trace-approve-1");
        try {
            HitlDecisionResponse approvedResp = service.approve(
                    "42", "hitl_svc_001", "Bearer stu-jwt",
                    new ApproveHitlRequest(Map.of(
                            "knowledgePointId", 99999L,
                            "title", "[RANKED] 微调后的笔记标题",
                            "content", "核心原则梳理"
                    )));
            assertThat(approvedResp.idempotentReplay()).isFalse();
            assertThat(approvedResp.memoryRecorded()).isTrue();
            assertThat(approvedResp.proposal().status()).isEqualTo("APPROVED");
            assertThat(approvedResp.proposal().resultResourceId()).isEqualTo(888L);
            assertThat(approvedResp.proposal().title()).doesNotContain("RANKED");
        } finally {
            MDC.clear();
        }

        // 4. 对已 APPROVED 提案重复点击确认 -> 幂等返回且绝不再调 learning-service
        HitlDecisionResponse replayed = service.approve("42", "hitl_svc_001", "Bearer stu-jwt", null);
        assertThat(replayed.idempotentReplay()).isTrue();
        assertThat(replayed.proposal().status()).isEqualTo("APPROVED");
        // 已执行完不可再拒绝 -> 409
        assertThatThrownBy(() -> service.reject("42", "hitl_svc_001", null))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.CONFLICT));

        // 5. 拒绝提案并回写记忆；已拒绝提案不可再审批 -> 409
        HitlDecisionResponse rejectedResp = service.reject("42", "hitl_svc_002", new RejectHitlRequest("我自己记录过了"));
        assertThat(rejectedResp.proposal().status()).isEqualTo("REJECTED");
        assertThat(rejectedResp.memoryRecorded()).isTrue();
        assertThatThrownBy(() -> service.approve("42", "hitl_svc_002", "Bearer stu-jwt", null))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.CONFLICT));

        // 校验会话记忆已写入成对的 USER / ASSISTANT 消息且保留审批与拒绝轨迹
        AgentState state = agentStateStore.get("42", "tutor:chat-9", "agent_state", AgentState.class).orElseThrow();
        assertThat(state.getContext()).hasSize(4);
        assertThat(state.getContext().get(0).getRole()).isEqualTo(MsgRole.USER);
        assertThat(state.getContext().get(0).getTextContent()).contains("微调后的笔记标题");
        assertThat(state.getContext().get(1).getRole()).isEqualTo(MsgRole.ASSISTANT);
        assertThat(state.getContext().get(2).getRole()).isEqualTo(MsgRole.USER);
        assertThat(state.getContext().get(2).getTextContent()).contains("已拒绝").contains("我自己记录过了");
        assertThat(state.getContext().get(3).getRole()).isEqualTo(MsgRole.ASSISTANT);

        // 6. 下游失败保留 FAILED 状态并支持后续安全重试成功
        assertThatThrownBy(() -> service.approve("42", "hitl_svc_004", "Bearer stu-jwt", null))
                .isInstanceOf(AiFailure.class);
        assertThat(proposalStore.findById("hitl_svc_004").orElseThrow().status()).isEqualTo(HitlProposalStatus.FAILED);

        HitlDecisionResponse retried = service.approve("42", "hitl_svc_004", "Bearer stu-jwt", null);
        assertThat(retried.proposal().status()).isEqualTo("APPROVED");

        // 7. 过期提案 -> 410 GONE
        clockMs.addAndGet(20_000L);
        assertThatThrownBy(() -> service.approve("42", "hitl_svc_003", "Bearer stu-jwt", null))
                .isInstanceOf(AiFailure.class)
                .satisfies(ex -> assertThat(((AiFailure) ex).status()).isEqualTo(HttpStatus.GONE));
        assertThat(proposalStore.findById("hitl_svc_003").orElseThrow().status()).isEqualTo(HitlProposalStatus.EXPIRED);

        server.verify();
    }

    private static HitlProposal noteProposal(String id, String studentId, String sessionId, long createdAt, long expiresAt) {
        return new HitlProposal(
                id,
                studentId,
                sessionId,
                HitlActionType.CREATE_LEARNING_NOTE,
                HitlActionType.CREATE_LEARNING_NOTE.toolName(),
                "数据流图笔记",
                "整理核心定义",
                Map.of("knowledgePointId", 12L, "knowledgePointName", "数据流图", "title", "数据流图笔记", "content", "原始内容"),
                List.of("title", "content"),
                HitlProposalStatus.PENDING,
                createdAt,
                expiresAt,
                null,
                null,
                null,
                "/notes?knowledgePointId=12",
                null,
                null
        );
    }
}
