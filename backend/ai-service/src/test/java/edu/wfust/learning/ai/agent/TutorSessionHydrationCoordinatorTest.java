package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TutorSessionHydrationCoordinatorTest {

    @Test
    void hydratesRemoteHistoryIntoStateStoreAndRecallsOlderTurns() {
        var stateStore = mock(AgentStateStore.class);
        var client = mock(LearningContextClient.class);
        when(client.fetchSessionHistoryForHydration(any(), eq("s-1"), anyInt())).thenReturn(List.of(
                new LearningContextClient.HydratedHistoryEntry("USER", "什么是需求分析？"),
                new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "需求分析是明确系统边界与功能的过程。"),
                new LearningContextClient.HydratedHistoryEntry("USER", "什么是用例图？"),
                new LearningContextClient.HydratedHistoryEntry("ASSISTANT", "用例图描述参与者与系统交互。"),
                new LearningContextClient.HydratedHistoryEntry("USER", "再复习一下")
        ));
        var req = new AnswerRequest("再复习一下", edu.wfust.learning.ai.QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "s-1", false, null, List.of(), null);
        var ctx = new StudentRequestContext("11", "Bearer tok", "trace-h1", "s-1", false, Duration.ofSeconds(10), null);

        boolean hydrated = TutorSessionHydrationCoordinator.hydrateSessionStateIfMissing(
                "11", "tutor:s-1", req, ctx, stateStore, client, new AgentScopeProperties(), null, null
        );
        assertThat(hydrated).isTrue();
        verify(stateStore).save(eq("11"), eq("tutor:s-1"), eq(HitlProposalService.AGENT_STATE_KEY), any(AgentState.class));
    }
}
