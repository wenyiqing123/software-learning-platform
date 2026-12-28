package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiModelClient;
import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.AgentLoopState;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.AgentLoopStoppedException;
import edu.wfust.learning.ai.agent.runtime.AgentStopReason;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoopGuardFallbackTest {

    @Test
    void markLoopDetectedUsesFriendlyChineseLabelWithoutExposingInternalToolName() {
        StudentRequestContext ctx = new StudentRequestContext(
                "9", "Bearer stu", "trace-l1", "21", false, Duration.ofSeconds(10), null);
        ctx.markLoopDetected("call_graph_evidence_coach");
        assertThat(ctx.isLoopDetected()).isTrue();
        assertThat(ctx.loopInterruptionMessage())
                .contains("图谱核查专员")
                .doesNotContain("call_graph_evidence_coach");
    }

    @Test
    void finalizeStoppedResponseSynthesizesGroundedFallbackAnswerWhenLoopDetectedWithEvidence() {
        AgentScopeProperties props = new AgentScopeProperties();
        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                mock(AgentScopeModelFactory.class),
                null,
                null,
                null,
                null,
                new BoundedInMemoryAgentStateStore()
        );
        AiModelClient fallbackModel = mock(AiModelClient.class);
        ModelSettings settings = mock(ModelSettings.class);
        when(settings.configured()).thenReturn(true);
        when(fallbackModel.settings()).thenReturn(settings);
        when(fallbackModel.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(
                        new AssistantMessage("需求分析阶段最容易遗漏非功能需求与边界约束[1]。")))));
        orchestrator.setFallbackModelClient(fallbackModel);

        AnswerRequest request = new AnswerRequest("帮我分析需求分析阶段最容易出错的点", QaMode.RANKED);
        StudentRequestContext ctx = new StudentRequestContext(
                "9", "Bearer stu", "trace-l2", "21", false, Duration.ofSeconds(10), null);
        ctx.recordKnowledge(new PythonKnowledgeResponse(
                "需求分析",
                List.of(new PythonEntity("需求分析", "需求分析", "kg", 0.92)),
                List.of(new PythonTriple("需求分析", "易错点", "遗漏非功能需求与边界约束", 0.91)),
                "", true, "tpl"));

        AgentLoopStoppedException stopped = new AgentLoopStoppedException(
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentStopReason.LOOP_DETECTED,
                "检测到「图谱核查专员」重复调用无新进展，已自动切换为基于现有证据整理回答。");

        AnswerResponse response = orchestrator.finalizeStoppedResponse(
                request, ctx, stopped, 1200L, 100L, 1100L, null, "TUTOR_STREAM");
        assertThat(response.answer())
                .contains("需求分析阶段最容易遗漏非功能需求与边界约束")
                .contains("已跳过重复图谱核查")
                .doesNotContain("call_graph_evidence_coach");
    }

    @Test
    void finalizeStoppedResponseFormatsRetrievedTriplesWhenFallbackModelUnavailable() {
        AgentScopeProperties props = new AgentScopeProperties();
        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                mock(AgentScopeModelFactory.class),
                null,
                null,
                null,
                null,
                new BoundedInMemoryAgentStateStore()
        );
        AnswerRequest request = new AnswerRequest("需求分析阶段要注意什么", QaMode.RANKED);
        StudentRequestContext ctx = new StudentRequestContext(
                "9", "Bearer stu", "trace-l3", "22", false, Duration.ofSeconds(10), null);
        ctx.recordKnowledge(new PythonKnowledgeResponse(
                "需求分析",
                List.of(new PythonEntity("需求分析", "需求分析", "kg", 0.92)),
                List.of(new PythonTriple("需求分析", "产物", "需求规格说明书", 0.88)),
                "", true, "tpl"));

        AgentLoopStoppedException stopped = new AgentLoopStoppedException(
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentStopReason.LOOP_DETECTED,
                "检测到「图谱核查专员」重复调用无新进展，已自动切换为基于现有证据整理回答。");

        AnswerResponse response = orchestrator.finalizeStoppedResponse(
                request, ctx, stopped, 900L, 100L, 800L, null, "TUTOR_STREAM");
        assertThat(response.answer())
                .contains("需求分析")
                .contains("需求规格说明书")
                .contains("已跳过重复图谱核查")
                .doesNotContain("call_graph_evidence_coach");
    }
}
