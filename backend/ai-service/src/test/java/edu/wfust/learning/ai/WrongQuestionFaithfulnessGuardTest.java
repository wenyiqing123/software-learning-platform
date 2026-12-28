package edu.wfust.learning.ai;

import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.OptionItem;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.TripleInput;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeRequest;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeResponse;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WrongQuestionFaithfulnessGuardTest {

    @Test
    void interceptsContradictedLlmExplanationAndFallsBackToDeterministicRuleGuard() {
        AiModelClient modelClient = mock(AiModelClient.class);
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);

        // LLM hallucinates a polarity contradiction against the KG triple ("白盒测试", "检查", "内部逻辑路径")
        String contradictedJson = """
                {
                  "errorType": "概念混淆",
                  "rootCause": "白盒测试完全不检查内部逻辑路径，仅关注外部接口表现。",
                  "conceptContrast": "黑盒测试才检查内部逻辑路径。",
                  "relatedTriples": [
                    {"subject": "白盒测试", "predicate": "检查", "object": "内部逻辑路径", "interpretation": "验证路径"}
                  ],
                  "remediationSteps": ["重新复习"]
                }
                """;
        when(modelClient.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(contradictedJson)))));

        WrongQuestionAnalyzeService service = new WrongQuestionAnalyzeService(
                modelClient, enhancer, new AgentScopeProperties()
        );
        WrongQuestionAnalyzeRequest req = new WrongQuestionAnalyzeRequest(
                "关于白盒测试的核心对象，下列哪项正确？",
                List.of(new OptionItem("A", "检查内部逻辑路径"), new OptionItem("B", "仅看外部需求")),
                List.of("A"),
                List.of("B"),
                "白盒测试依据程序内部结构检查内部逻辑路径。",
                List.of(),
                "白盒测试",
                List.of(new TripleInput("白盒测试", "检查", "内部逻辑路径", 0.96))
        );

        WrongQuestionAnalyzeResponse resp = service.analyze(req);

        assertThat(resp.source()).isEqualTo("RULE_FAITHFULNESS_GUARD");
        assertThat(resp.faithfulnessAudit()).isNotNull();
        assertThat(resp.faithfulnessAudit().guardTriggered()).isTrue();
        assertThat(resp.faithfulnessAudit().contradictedClaims()).isGreaterThan(0);
        assertThat(resp.rootCause()).doesNotContain("白盒测试完全不检查内部逻辑路径");
    }

    @Test
    void preservesConsistentLlmExplanationAndSkipsBlockingWhenTriplesAreEmpty() {
        AiModelClient modelClient = mock(AiModelClient.class);
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);

        String faithfulJson = """
                {
                  "errorType": "概念混淆",
                  "rootCause": "白盒测试检查内部逻辑路径，而你误将其当作不看代码结构的黑盒测试。",
                  "conceptContrast": "白盒测试检查内部逻辑路径；黑盒测试依据需求规格说明书。",
                  "relatedTriples": [
                    {"subject": "白盒测试", "predicate": "检查", "object": "内部逻辑路径", "interpretation": "核心判据"}
                  ],
                  "remediationSteps": ["完成变式题"]
                }
                """;
        when(modelClient.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(faithfulJson)))));

        WrongQuestionAnalyzeService service = new WrongQuestionAnalyzeService(
                modelClient, enhancer, new AgentScopeProperties()
        );
        WrongQuestionAnalyzeRequest withTriples = new WrongQuestionAnalyzeRequest(
                "关于白盒测试的核心对象，下列哪项正确？",
                List.of(new OptionItem("A", "检查内部逻辑路径"), new OptionItem("B", "仅看外部需求")),
                List.of("A"),
                List.of("B"),
                "白盒测试检查内部逻辑路径。",
                List.of(),
                "白盒测试",
                List.of(
                        new TripleInput("白盒测试", "检查", "内部逻辑路径", 0.96),
                        new TripleInput("黑盒测试", "依据", "需求规格说明书", 0.94)
                )
        );

        WrongQuestionAnalyzeResponse okResp = service.analyze(withTriples);
        assertThat(okResp.source()).isEqualTo("LLM");
        assertThat(okResp.faithfulnessAudit()).isNotNull();
        assertThat(okResp.faithfulnessAudit().guardTriggered()).isFalse();
        assertThat(okResp.faithfulnessAudit().contradictedClaims()).isZero();

        // Zero-triple offline scenario must not falsely block LLM output
        WrongQuestionAnalyzeRequest emptyTriples = new WrongQuestionAnalyzeRequest(
                "关于软件工程通用常识",
                List.of(),
                List.of("A"),
                List.of("B"),
                "基础解析",
                List.of(),
                "",
                List.of()
        );
        WrongQuestionAnalyzeResponse emptyResp = service.analyze(emptyTriples);
        assertThat(emptyResp.source()).isEqualTo("LLM");
        assertThat(emptyResp.faithfulnessAudit()).isNull();
    }
}
