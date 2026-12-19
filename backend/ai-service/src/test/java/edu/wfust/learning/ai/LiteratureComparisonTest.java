package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.ai.client.PythonTriple.TripleProvenance;
import org.junit.jupiter.api.Test;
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

class LiteratureComparisonTest {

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

    private static PythonKnowledgeResponse sampleKnowledge(String question) {
        return new PythonKnowledgeResponse(
                question,
                List.of(new PythonEntity("数据流图DFD", "数据流图DFD", "request", 1.0)),
                List.of(
                        new PythonTriple("数据流图DFD", "注意", "禁止出现黑洞加工", 0.88,
                                new TripleProvenance("dfd.pptx", "s2", List.of(2), "如果一个加工只有输入没有输出，通常称为黑洞加工，绘图时应避免。", List.of())),
                        new PythonTriple("数据流图DFD", "包含", "加工、数据流、数据存储", 0.82,
                                new TripleProvenance("dfd.pptx", "s1", List.of(1), "数据流图主要包含加工、数据流、数据存储和外部实体四类基本元素。", List.of())),
                        new PythonTriple("数据流图DFD", "定义", "描绘数据流动变换", 0.75,
                                new TripleProvenance("dfd.pptx", "s1", List.of(1), "数据流图DFD是结构化分析阶段常用的图形化建模工具。", List.of()))
                ),
                "RAW PYTHON PROMPT",
                true,
                "template"
        );
    }

    @Test
    void compareLiteratureRunsFourArmsSharingOneSnapshotWithoutChangingLegacyCompareArms() {
        String question = "数据流图DFD是什么，绘图有哪些注意事项？";
        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.spaceId()).thenReturn(3);
        when(knowledgeClient.retrieve(eq(question), anyList(), anyList())).thenReturn(sampleKnowledge(question));

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("回答内容 [1][2]")))));

        AnswerService service = buildService(knowledgeClient, chatModel);
        List<AnswerResponse> lit = service.compareLiterature(question);

        assertThat(lit).hasSize(4);
        assertThat(lit).extracting(AnswerResponse::mode)
                .containsExactly(QaMode.DIRECT, QaMode.ABLATION_FLAT_TRIPLES, QaMode.ABLATION_KGCDP_GROUPED, QaMode.HYBRID_KG_PASSAGE);
        assertThat(lit).allSatisfy(r -> assertThat(r.experimentType()).isEqualTo("KG_LITERATURE"));

        // FLAT 臂：平铺三元组，无主题组头、无课件原文
        assertThat(lit.get(1).prompt()).contains("[1] 数据流图DFD — 注意 — 禁止出现黑洞加工");
        assertThat(lit.get(1).prompt()).doesNotContain("【主题组", "课件原文：");

        // KGCDP 分组臂：有主题组头且定义排在注意之前，无课件原文
        String kgcdpPrompt = lit.get(2).prompt();
        assertThat(kgcdpPrompt).contains("【主题组 1：数据流图DFD（核心概念）】");
        assertThat(kgcdpPrompt.indexOf("定义")).isLessThan(kgcdpPrompt.indexOf("注意"));
        assertThat(kgcdpPrompt).doesNotContain("课件原文：");

        // HYBRID 双源融合臂：同时具备主题组头与课件原文
        String hybridPrompt = lit.get(3).prompt();
        assertThat(hybridPrompt).contains("【主题组 1：数据流图DFD（核心概念）】", "课件原文：“");
        assertThat(hybridPrompt).contains("图形化建模工具", "黑洞加工");

        // 共享单次检索快照
        verify(knowledgeClient, times(1)).retrieve(eq(question), anyList(), anyList());

        // 原 METHODS 对照接口严格保持 3 臂契约不变
        List<AnswerResponse> legacyPrimary = service.compare(question, false);
        assertThat(legacyPrimary).hasSize(3);
        assertThat(legacyPrimary).extracting(AnswerResponse::mode)
                .containsExactly(QaMode.DIRECT, QaMode.TRIPLES, QaMode.RANKED);
    }

    @Test
    void literatureModesAreExperimentOnlyAndPreserveLegacyAblationSize() {
        assertThat(QaMode.ABLATION_FLAT_TRIPLES.experimentOnly()).isTrue();
        assertThat(QaMode.ABLATION_KGCDP_GROUPED.experimentOnly()).isTrue();
        assertThat(QaMode.HYBRID_KG_PASSAGE.experimentOnly()).isTrue();
        assertThat(AnswerComparisonCoordinator.LITERATURE_ARMS).hasSize(4);

        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);
        when(knowledgeClient.spaceId()).thenReturn(3);
        when(knowledgeClient.retrieveUntruncated("问题")).thenReturn(sampleKnowledge("问题"));
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("回答")))));

        AnswerService service = buildService(knowledgeClient, chatModel);
        List<AnswerResponse> withAblations = service.compare("问题", true);
        assertThat(withAblations).hasSize(7);
    }
}
