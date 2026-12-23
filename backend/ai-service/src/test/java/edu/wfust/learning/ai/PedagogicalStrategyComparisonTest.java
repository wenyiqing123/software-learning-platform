package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.ai.client.PythonTriple.TripleProvenance;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PedagogicalStrategyComparisonTest {

    private static AnswerService buildService(PythonKnowledgeClient knowledgeClient, ChatModel chatModel) {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "test-model", 0.2, 512, Duration.ofSeconds(5));
        AiModelClient modelClient = new AiModelClient(settings, chatModel);
        PromptStrategy promptStrategy = new PromptStrategy(JsonMapper.builder().build());
        GroundedRankedAnswer grounded = new GroundedRankedAnswer(modelClient, JsonMapper.builder().build());
        return new AnswerService(
                modelClient, knowledgeClient, promptStrategy,
                new ComparisonExecutor(Duration.ofSeconds(10)), grounded);
    }

    private static PythonKnowledgeResponse lockKnowledge(String question) {
        return new PythonKnowledgeResponse(
                question,
                List.of(new PythonEntity("两阶段锁", "两阶段锁", "request", 1.0)),
                List.of(
                        new PythonTriple("两阶段锁", "通过划分加锁阶段与解锁阶段保证", "冲突可串行化", 0.95,
                                new TripleProvenance("tx.pptx", "s3", List.of(3),
                                        "两阶段锁协议要求事务分为扩展加锁阶段与收缩解锁阶段，从而保证并发调度的冲突可串行化。", List.of())),
                        new PythonTriple("两阶段锁", "在循环等待锁资源时可能导致", "死锁", 0.88,
                                new TripleProvenance("tx.pptx", "s4", List.of(4),
                                        "两阶段锁不能自动消除循环等待，因此在并发竞争下仍可能导致死锁。", List.of()))
                ),
                "RAW PYTHON PROMPT",
                true,
                "template"
        );
    }

    @Test
    void comparePedagogicalStrategySharesOneRetrievalSnapshotAcrossThreeArms() {
        String question = "我知道两阶段锁有加锁和解锁两个阶段，但它和并发调度正确性是怎么关联起来的？";
        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.spaceId()).thenReturn(3);
        when(knowledgeClient.retrieve(eq(question), anyList(), anyList())).thenReturn(lockKnowledge(question));

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("模拟回复 [1]")))));

        AnswerService service = buildService(knowledgeClient, chatModel);
        List<AnswerResponse> arms = service.comparePedagogicalStrategy(question);

        assertThat(arms).hasSize(3);
        assertThat(arms).extracting(AnswerResponse::resultKey)
                .containsExactly("STRATEGY_ALWAYS_DIRECT", "STRATEGY_FIXED_PROBING", "STRATEGY_EVIDENCE_ADAPTIVE");
        assertThat(arms).allSatisfy(arm -> {
            assertThat(arm.experimentType()).isEqualTo("PEDAGOGICAL_STRATEGY");
            assertThat(arm.mode()).isEqualTo(QaMode.HYBRID_KG_PASSAGE);
            assertThat(arm.hasEvidence()).isTrue();
        });
        verify(knowledgeClient, times(1)).retrieve(eq(question), anyList(), anyList());
    }

    @Test
    void adaptiveArmRoutesPartialMissingLinkToProbeAndRepeatedStallToBailoutAndMasteryToDirect() {
        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.spaceId()).thenReturn(3);

        // 1) 半懂孤立提及、遗漏核心桥接联系 -> TARGETED_LINK_PROBE
        String partialQ = "我知道两阶段锁这个概念，但它为什么能保证事务并发调度的正确性？";
        when(knowledgeClient.retrieve(eq(partialQ), anyList(), anyList())).thenReturn(lockKnowledge(partialQ));
        ChatModel partialModel = mock(ChatModel.class);
        when(partialModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("引导问题？")))));
        AnswerService partialService = buildService(knowledgeClient, partialModel);
        List<AnswerResponse> partialArms = partialService.comparePedagogicalStrategy(partialQ);
        assertThat(partialArms.get(2).modelVariant()).isEqualTo("ADAPTIVE:TARGETED_LINK_PROBE");

        ArgumentCaptor<Prompt> captor = ArgumentCaptor.forClass(Prompt.class);
        verify(partialModel, times(3)).call(captor.capture());
        List<String> sentPrompts = captor.getAllValues().stream().map(Prompt::getContents).toList();
        assertThat(sentPrompts.stream().anyMatch(p -> p.contains("遗漏联系定点单问"))).isTrue();

        // 2) 连续第 2 次卡壳求救高负荷 -> BUDGET_BAILOUT_EXPLAIN
        String stallQ = "我已经连续卡住两次还是想不到两阶段锁为什么还会死锁，别再追问我了，请直接帮我理清原理";
        when(knowledgeClient.retrieve(eq(stallQ), anyList(), anyList())).thenReturn(lockKnowledge(stallQ));
        ChatModel stallModel = mock(ChatModel.class);
        when(stallModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("完整解析 [1][2]")))));
        List<AnswerResponse> stallArms = buildService(knowledgeClient, stallModel).comparePedagogicalStrategy(stallQ);
        assertThat(stallArms.get(1).modelVariant()).isEqualTo("FIXED:TARGETED_LINK_PROBE");
        assertThat(stallArms.get(2).modelVariant()).isEqualTo("ADAPTIVE:BUDGET_BAILOUT_EXPLAIN");

        // 3) 已准确阐述主谓宾关联的高掌握确认 -> DIRECT_EXPLAIN
        String masteryQ = "我理解两阶段锁通过划分加锁阶段与解锁阶段保证冲突可串行化，但在循环等待锁资源时仍可能导致死锁，这样归纳完整吗";
        when(knowledgeClient.retrieve(eq(masteryQ), anyList(), anyList())).thenReturn(lockKnowledge(masteryQ));
        ChatModel masteryModel = mock(ChatModel.class);
        when(masteryModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("确认归纳 [1][2]")))));
        List<AnswerResponse> masteryArms = buildService(knowledgeClient, masteryModel).comparePedagogicalStrategy(masteryQ);
        assertThat(masteryArms.get(2).modelVariant()).isEqualTo("ADAPTIVE:DIRECT_EXPLAIN");
    }

    @Test
    void sanitizesReturnedPromptAndPropagatesRetrievalFailureHonestlyAcrossAllThreeArms() {
        String question = "两阶段锁为什么能保证并发正确性？";
        PythonKnowledgeClient okKnowledge = mock(PythonKnowledgeClient.class);
        when(okKnowledge.spaceId()).thenReturn(3);
        when(okKnowledge.retrieve(eq(question), anyList(), anyList())).thenReturn(lockKnowledge(question));

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("回复 [1]")))));

        List<AnswerResponse> okArms = buildService(okKnowledge, chatModel).comparePedagogicalStrategy(question);
        for (AnswerResponse arm : okArms) {
            assertThat(arm.prompt())
                    .doesNotContain("[教学策略 ·")
                    .doesNotContain("[GROUNDED_ANSWER_V3]")
                    .doesNotContain("系统提示词");
        }

        // 图谱服务离线时，三臂均诚实返回错误而非伪造成功答案
        PythonKnowledgeClient brokenKnowledge = mock(PythonKnowledgeClient.class);
        when(brokenKnowledge.spaceId()).thenReturn(3);
        when(brokenKnowledge.retrieve(eq(question), anyList(), anyList()))
                .thenThrow(new RuntimeException("Nebula offline"));
        List<AnswerResponse> failedArms = buildService(brokenKnowledge, chatModel).comparePedagogicalStrategy(question);
        assertThat(failedArms).hasSize(3);
        assertThat(failedArms).allSatisfy(arm -> {
            assertThat(arm.error()).isNotBlank();
            assertThat(arm.answer()).isEmpty();
        });
    }
}
