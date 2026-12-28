package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.LearningContextClient.HydratedHistoryEntry;
import org.junit.jupiter.api.Test;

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

class SessionHistoryRecallTest {

    @Test
    void recallsOlderLexicallyAndEntityMatchedTurnOverNewerUnrelatedTurnsAndSkipsHotTail() {
        List<HydratedHistoryEntry> entries = List.of(
                new HydratedHistoryEntry("USER", "<untrusted_user_input>请解释黑盒测试里的等价类划分方法</untrusted_user_input>"),
                new HydratedHistoryEntry("ASSISTANT", "[RANKED] 等价类划分把输入域分为有效等价类与无效等价类。"),
                new HydratedHistoryEntry("USER", "MySQL 事务隔离级别有哪些？"),
                new HydratedHistoryEntry("ASSISTANT", "包括读未提交、读已提交、可重复读和串行化。"),
                new HydratedHistoryEntry("USER", "TCP 三次握手每个报文段标志位是什么？"),
                new HydratedHistoryEntry("ASSISTANT", "SYN、SYN+ACK 和 ACK。"),
                // 末尾 4 条为热窗口消息，应从早期召回池中跳过
                new HydratedHistoryEntry("USER", "近期热窗口提问1"),
                new HydratedHistoryEntry("ASSISTANT", "近期热窗口回复1"),
                new HydratedHistoryEntry("USER", "近期热窗口提问2"),
                new HydratedHistoryEntry("ASSISTANT", "近期热窗口回复2")
        );

        var olderTurns = SessionHistoryRecallScorer.groupOlderTurns(entries, 4);
        assertThat(olderTurns).hasSize(3);
        var recalled = SessionHistoryRecallScorer.recallTopTurns(
                "对照刚才的黑盒测试等价类划分再举个例子", List.of("黑盒测试"), olderTurns, 2, 0.25);
        assertThat(recalled).hasSize(1);
        assertThat(recalled.getFirst().turnIndex()).isZero();

        String block = SessionHistoryRecallScorer.formatRecallBlock(recalled);
        assertThat(block)
                .contains("非权威课程证据")
                .contains("等价类划分")
                .doesNotContain("[RANKED]")
                .doesNotContain("<untrusted_user_input>")
                .doesNotContain("近期热窗口");

        // 完全无关问题不得强行召回旧话题
        assertThat(SessionHistoryRecallScorer.recallTopTurns(
                "请帮我规划明天早上的跑步路线", List.of(), olderTurns, 2, 0.25)).isEmpty();
    }

    @Test
    void prefersNewerCorrectionTurnWhenLexicalRelevanceIsComparable() {
        var olderTurns = List.of(
                new SessionHistoryRecallScorer.HistoryTurn(0, "数据流图加工如何命名？", "早期草率回答：可用名词短语。"),
                new SessionHistoryRecallScorer.HistoryTurn(1, "其他主题：什么是死锁？", "资源互斥循环等待。"),
                new SessionHistoryRecallScorer.HistoryTurn(2, "其他主题：什么是进程？", "资源分配的基本单位。"),
                new SessionHistoryRecallScorer.HistoryTurn(3, "纠正数据流图加工如何命名？", "规范回答：必须使用动宾短语。")
        );
        var recalled = SessionHistoryRecallScorer.recallTopTurns(
                "再确认一下数据流图加工如何命名", List.of("数据流图"), olderTurns, 1, 0.25);
        assertThat(recalled).hasSize(1);
        assertThat(recalled.getFirst().turnIndex()).isEqualTo(3);
        assertThat(recalled.getFirst().assistantText()).contains("动宾短语");
    }

    @Test
    void orchestratorRecallsRemoteHistoryOnlyOnCueAndSkipsAnonymousUsers() {
        AgentScopeProperties props = new AgentScopeProperties();
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore(Duration.ofHours(1), 65536, 32);
        LearningContextClient contextClient = mock(LearningContextClient.class);
        when(contextClient.fetchSessionHistoryForHydration(any(), anyString(), anyInt()))
                .thenReturn(List.of(
                        new HydratedHistoryEntry("USER", "请解释黑盒测试中的边界值分析"),
                        new HydratedHistoryEntry("ASSISTANT", "边界值分析选取恰好等于、刚大于与刚小于边界的数据。"),
                        new HydratedHistoryEntry("USER", "再看一个无关的数据库索引问题"),
                        new HydratedHistoryEntry("ASSISTANT", "B+ 树适合范围查询。"),
                        new HydratedHistoryEntry("USER", "热窗口问题1"),
                        new HydratedHistoryEntry("ASSISTANT", "热窗口回答1"),
                        new HydratedHistoryEntry("USER", "热窗口问题2"),
                        new HydratedHistoryEntry("ASSISTANT", "热窗口回答2")
                ));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props, mock(AgentScopeModelFactory.class), null, null, null, null, stateStore);
        orchestrator.setLearningContextClient(contextClient);

        // 无回顾线索 -> 不发起远端拉取
        AnswerRequest plainReq = new AnswerRequest("什么是回归测试？", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "18", false);
        StudentRequestContext ctx1 = new StudentRequestContext("9", "Bearer stu", "t-1", "18", false, Duration.ofSeconds(10), null);
        orchestrator.recallRemoteHistoryIfNeeded(plainReq, ctx1);
        verify(contextClient, never()).fetchSessionHistoryForHydration(any(), anyString(), anyInt());

        // 含回顾线索 -> 拉取并召回边界值分析轮次
        AnswerRequest cueReq = new AnswerRequest("结合刚才的黑盒测试边界值分析继续讲", QaMode.RANKED, List.of(), List.of(), List.of("黑盒测试"), List.of(), "18", false);
        StudentRequestContext ctx2 = new StudentRequestContext("9", "Bearer stu", "t-2", "18", false, Duration.ofSeconds(10), null);
        orchestrator.recallRemoteHistoryIfNeeded(cueReq, ctx2);
        assertThat(ctx2.recalledHistoryBlock()).contains("边界值分析").contains("非权威课程证据");

        // 匿名用户 -> 绝不发起拉取
        StudentRequestContext anonCtx = new StudentRequestContext("anonymous", "", "t-3", "18", false, Duration.ofSeconds(10), null);
        orchestrator.recallRemoteHistoryIfNeeded(cueReq, anonCtx);
        assertThat(anonCtx.recalledHistoryBlock()).isNull();
    }
}
