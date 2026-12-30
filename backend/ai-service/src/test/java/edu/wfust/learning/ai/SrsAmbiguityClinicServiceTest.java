package edu.wfust.learning.ai;

import edu.wfust.learning.ai.SrsAmbiguityClinicModels.SrsEvaluateRequest;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SrsAmbiguityClinicServiceTest {

    @Test
    void evaluatesSrsRewriteAndSyncsObservabilityAndTrajectory() {
        AclSafeRedisEpisodicMemoryStore episodic = mock(AclSafeRedisEpisodicMemoryStore.class);
        AclSafeRedisDialogueTrajectoryStore trajectory = mock(AclSafeRedisDialogueTrajectoryStore.class);
        AgentObservabilityStore obs = mock(AgentObservabilityStore.class);

        SrsAmbiguityClinicService service = new SrsAmbiguityClinicService(null, null, episodic, trajectory, obs);
        assertThat(service.listCases()).hasSize(6);

        var res = service.evaluate(new SrsEvaluateRequest(
                "login-fast-response",
                List.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR", "MISSING_EXCEPTION"),
                "当 500 并发用户登录时 P95 响应时间 <= 1.5s，若密码错误 5 次锁定 15 分钟返回 HTTP 429。"
        ), "9");
        assertThat(res.evaluation().passed()).isTrue();
        assertThat(res.graphAvailable()).isFalse();
        verify(obs).recordPedagogyLabRun(eq("SRS_AMBIGUITY_CLINIC"), eq("SRS 需求歧义诊所"), anyInt(), eq(true), eq(true), anyLong());
        verify(trajectory).recordObservation(eq("9"), eq("需求分析"), org.mockito.ArgumentMatchers.anyDouble(), eq("SRS_AMBIGUITY_CLINIC"));

        assertThatThrownBy(() -> service.evaluate(new SrsEvaluateRequest("unknown-srs", List.of("VAGUE_ADJECTIVE"), "当系统超时 3 秒时返回错误提示。"), "9"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
