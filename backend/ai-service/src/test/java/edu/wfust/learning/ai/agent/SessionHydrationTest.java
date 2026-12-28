package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SessionHydrationTest {

    @Test
    void learningContextClientValidatesNumericSessionIdScrubsOutputAndHandlesErrorsGracefully() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://127.0.0.1:8081");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        LearningContextClient client = new LearningContextClient(builder.build(), new ObjectMapper());
        StudentRequestContext ctx = new StudentRequestContext(
                "9", "Bearer stu-jwt", "trace-h1", "12", false, Duration.ofSeconds(10), null);

        // 非正整数 sessionId 必须本地拦截防路径注入，绝不发起 HTTP 请求
        assertThat(client.fetchSessionHistoryForHydration(ctx, "../admin", 10)).isEmpty();
        assertThat(client.fetchSessionHistoryForHydration(ctx, "0", 10)).isEmpty();
        server.verify();

        // 合法 ID 透传 JWT 与 traceId，仅提取 USER/ASSISTANT 并脱敏
        server.expect(requestTo("http://127.0.0.1:8081/api/tutor/sessions/12/messages"))
                .andExpect(header("Authorization", "Bearer stu-jwt"))
                .andExpect(header("X-Request-Id", "trace-h1"))
                .andRespond(withSuccess("""
                        [
                          {"id":1,"role":"SYSTEM","content":"不应拉取"},
                          {"id":2,"role":"USER","content":"什么是黑盒测试？"},
                          {"id":3,"role":"ASSISTANT","content":"[RANKED] 黑盒测试关注外部行为规约。"}
                        ]
                        """, MediaType.APPLICATION_JSON));
        var entries = client.fetchSessionHistoryForHydration(ctx, "12", 10);
        assertThat(entries).hasSize(2);
        assertThat(entries.getFirst().role()).isEqualTo("USER");
        assertThat(entries.get(1).role()).isEqualTo("ASSISTANT");
        assertThat(entries.get(1).content()).doesNotContain("[RANKED]");
        server.verify();

        // 下游异常安静降级为空列表
        server.reset();
        server.expect(requestTo("http://127.0.0.1:8081/api/tutor/sessions/12/messages"))
                .andRespond(withServerError());
        assertThat(client.fetchSessionHistoryForHydration(ctx, "12", 10)).isEmpty();
        server.verify();
    }

    @Test
    void orchestratorHydratesExpiredSessionFromRemoteHistoryIntoSummaryAndRecentContext() {
        AgentScopeProperties props = new AgentScopeProperties();
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 65536, 32);
        LearningContextClient contextClient = mock(LearningContextClient.class);
        when(contextClient.fetchSessionHistoryForHydration(any(), anyString(), anyInt()))
                .thenReturn(List.of(
                        new LearningContextClient.HydratedHistoryEntry("USER", "第1轮：请详细介绍软件需求工程的核心任务与调研方法是什么？"),
                        new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "第1轮：需求工程包含获取、分析、规格说明与验证四个核心阶段。"),
                        new LearningContextClient.HydratedHistoryEntry("USER", "第2轮：用例图中包含与扩展关系有什么区别？"),
                        new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "第2轮：包含表示必然调用，扩展表示条件触发的可选行为。"),
                        new LearningContextClient.HydratedHistoryEntry("USER", "第3轮：数据流图加工应该如何规范命名？"),
                        new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "第3轮：加工统一采用动宾短语命名。"),
                        new LearningContextClient.HydratedHistoryEntry("USER", "第4轮：那数据流呢？"),
                        new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "第4轮：数据流采用名词或名词短语。")
                ));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                mock(AgentScopeModelFactory.class),
                null,
                null,
                null,
                null,
                stateStore
        );
        orchestrator.setLearningContextClient(contextClient);

        AnswerRequest request = new AnswerRequest("继续讲解父图子图平衡", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "12", false);
        StudentRequestContext reqCtx = new StudentRequestContext(
                "9", "Bearer stu-jwt", "trace-h2", "12", false, Duration.ofSeconds(10), null);
        reqCtx.recordKnowledge(new PythonKnowledgeResponse(
                "数据流图", List.of(new PythonEntity("数据流图", "数据流图", "kg", 0.95)), List.of(), "", true, "tpl"));

        boolean hydrated = orchestrator.hydrateSessionStateIfMissing("9", "tutor:12", request, reqCtx);
        assertThat(hydrated).isTrue();
        AgentState state = stateStore.get("9", "tutor:12", HitlProposalService.AGENT_STATE_KEY, AgentState.class).orElseThrow();
        assertThat(state.getSummary())
                .contains("非权威课程证据")
                .contains("涉及知识点：")
                .contains("数据流图")
                .contains("需求工程");
        assertThat(state.getContext()).hasSize(4);
        assertThat(state.getContext().getFirst().getRole()).isEqualTo(MsgRole.USER);
        assertThat(state.getContext().getFirst().getTextContent()).contains("第3轮");
    }

    @Test
    void orchestratorFallsBackToRequestHistoryMessagesWhenRemoteHydrationReturnsEmpty() {
        AgentScopeProperties props = new AgentScopeProperties();
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 65536, 32);
        LearningContextClient contextClient = mock(LearningContextClient.class);
        when(contextClient.fetchSessionHistoryForHydration(any(), anyString(), anyInt())).thenReturn(List.of());

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                mock(AgentScopeModelFactory.class),
                null,
                null,
                null,
                null,
                stateStore
        );
        orchestrator.setLearningContextClient(contextClient);

        List<String> fallbackHistory = List.of(
                "早期问题1：解释黑盒测试与等价类划分方法。",
                "早期回答1：黑盒测试从需求规格出发设计输入等价类。",
                "早期问题2：解释边界值分析如何选点。",
                "早期回答2：选取恰好等于及紧邻边界的值。",
                "近期问题3：那因果图适用什么场景？",
                "近期回答3：适合多输入条件组合约束。"
        );
        AnswerRequest request = new AnswerRequest("再举个例子", QaMode.RANKED, fallbackHistory, List.of(), List.of(), List.of(), "15", false);
        StudentRequestContext reqCtx = new StudentRequestContext(
                "9", "Bearer stu-jwt", "trace-h3", "15", false, Duration.ofSeconds(10), null);

        assertThat(orchestrator.hydrateSessionStateIfMissing("9", "tutor:15", request, reqCtx)).isTrue();
        AgentState state = stateStore.get("9", "tutor:15", HitlProposalService.AGENT_STATE_KEY, AgentState.class).orElseThrow();
        assertThat(state.getSummary()).contains("非权威课程证据").contains("黑盒测试");
        assertThat(state.getContext()).hasSize(4);

        // 匿名请求不调用远端也不落库
        StudentRequestContext anonCtx = new StudentRequestContext(
                "anonymous", "", "trace-h4", "15", false, Duration.ofSeconds(10), null);
        assertThat(orchestrator.hydrateSessionStateIfMissing("anonymous", "tutor:15", request, anonCtx)).isFalse();
        verify(contextClient, never()).fetchSessionHistoryForHydration(anonCtx, "15", 20);
    }
}
