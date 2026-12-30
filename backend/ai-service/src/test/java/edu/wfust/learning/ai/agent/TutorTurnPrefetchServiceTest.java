package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels;
import io.agentscope.core.state.AgentStateStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TutorTurnPrefetchServiceTest {

    @Test
    void runsIndependentReadsInParallelAndIsolatesFailures() {
        var reqCtx = new StudentRequestContext("11", "Bearer tok", "trace-1", "sess-1", false, Duration.ofSeconds(10), null);
        var wsService = mock(SessionWorkspaceFileService.class);
        var stateStore = mock(AgentStateStore.class);
        var learningClient = mock(LearningContextClient.class);

        when(wsService.listFiles(anyString(), anyString())).thenAnswer(inv -> {
            Thread.sleep(150);
            return new WorkspaceModels.WorkspaceFileListResponse("sess-1", 0L, 0, 10, 1024L, List.of());
        });
        when(stateStore.exists(anyString(), anyString())).thenAnswer(inv -> {
            Thread.sleep(150);
            return true;
        });
        when(learningClient.fetchLearnerScaffoldSignal(any(), any())).thenAnswer(inv -> {
            Thread.sleep(150);
            throw new IllegalStateException("downstream transient error");
        });

        var snap = TutorTurnPrefetchService.prefetch(
                reqCtx, "tutor:sess-1", true, true, "需求分析",
                wsService, stateStore, learningClient, null, Duration.ofSeconds(2)
        );

        assertThat(snap.hasPersistedHistory()).isTrue();
        assertThat(snap.learnerSignal()).isNull();
        // 3 个 150ms 任务并行执行，总耗时应显著低于串行 450ms
        assertThat(snap.prefetchMs()).isLessThan(380L);
    }

    @Test
    void skipsRedundantLookupsWhenAnonymousOrDisabled() {
        var reqCtx = new StudentRequestContext("anonymous", null, "trace-2", null, false, Duration.ofSeconds(5), null);
        var snap = TutorTurnPrefetchService.prefetch(
                reqCtx, null, true, true, null,
                mock(SessionWorkspaceFileService.class),
                mock(AgentStateStore.class),
                mock(LearningContextClient.class),
                null,
                Duration.ofSeconds(2)
        );
        assertThat(snap.hasPersistedHistory()).isFalse();
        assertThat(snap.workspaceFiles()).isEmpty();
        assertThat(snap.learnerSignal()).isNull();
    }
}
