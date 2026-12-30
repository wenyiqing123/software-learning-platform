package edu.wfust.learning.ai;

import edu.wfust.learning.ai.BlackBoxTestLabModels.BlackBoxEvaluateRequest;
import edu.wfust.learning.ai.BlackBoxTestLabModels.TestCaseInput;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class BlackBoxTestLabServiceTest {

    @Test
    void evaluatesCasesGracefullyWithoutGraphAndRecordsClosure() {
        AclSafeRedisEpisodicMemoryStore episodic = mock(AclSafeRedisEpisodicMemoryStore.class);
        AclSafeRedisDialogueTrajectoryStore trajectory = mock(AclSafeRedisDialogueTrajectoryStore.class);
        AgentObservabilityStore obs = mock(AgentObservabilityStore.class);

        BlackBoxTestLabService service = new BlackBoxTestLabService(null, null, episodic, trajectory, obs);
        assertThat(service.listCases()).hasSize(6);

        var res = service.evaluate(new BlackBoxEvaluateRequest("exam-grade-tier", List.of(
                new TestCaseInput("85", "良好")
        )), "9");
        assertThat(res.graphAvailable()).isFalse();
        assertThat(res.evaluation().passed()).isFalse();
        verify(obs).recordPedagogyLabRun(eq("BLACKBOX_TEST_LAB"), eq("黑盒 EP/BVA 测试台"), anyInt(), anyBoolean(), eq(true), anyLong());
        verify(trajectory).recordObservation(eq("9"), eq("等价类划分"), org.mockito.ArgumentMatchers.anyDouble(), eq("BLACKBOX_TEST_LAB"));

        assertThatThrownBy(() -> service.evaluate(new BlackBoxEvaluateRequest("no-such-case", List.of()), "9"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
