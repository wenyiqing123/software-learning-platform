package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TutorHintServiceTest {
    private final PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
    private final AiModelClient model = mock(AiModelClient.class);
    private final TutorHintService service = new TutorHintService(knowledge, model);
    private final PythonKnowledgeResponse evidence = new PythonKnowledgeResponse("问题", List.of(),
            List.of(new PythonTriple("数据流图", "包含", "加工", .9), new PythonTriple("加工", "命名", "动宾短语", .8)),
            "prompt", true, "template");

    @BeforeEach void setup() { when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList())).thenReturn(evidence); }

    @Test void levelOneReturnsThinkingDirectionWithoutCallingModel() {
        var result = service.hint(new TutorHintRequest("加工如何命名", 1));
        assertThat(result.level()).isEqualTo(1);
        assertThat(result.content()).contains("思考").doesNotContain("动宾短语");
        assertThat(result.evidence()).hasSize(2);
        verifyNoInteractions(model);
    }

    @Test void levelTwoReturnsCourseEvidenceButNotGeneratedAnswer() {
        var result = service.hint(new TutorHintRequest("加工如何命名", 2));
        assertThat(result.content()).contains("加工").contains("命名").contains("动宾短语");
        assertThat(result.nextLevelAvailable()).isTrue();
        verifyNoInteractions(model);
    }

    @Test void levelThreeUsesGroundedModelOnlyAfterEvidenceExists() {
        when(model.call(anyString(), anyString())).thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("加工的命名规则应使用动宾短语描述处理逻辑。")))));
        var result = service.hint(new TutorHintRequest("加工如何命名", 3));
        assertThat(result.content()).contains("动宾短语");
        assertThat(result.source()).isEqualTo("GRAPH_GROUNDED_MODEL");
        verify(model).call(contains("数据流图"), argThat(sys -> sys.contains("只根据给出的课程证据") && sys.contains("Markdown")));
    }

    @Test void noEvidenceNeverCallsModelAndDisclosesInsufficientEvidence() {
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse("问题", List.of(), List.of(), "", false, "template"));
        var result = service.hint(new TutorHintRequest("没有证据的问题", 3));
        assertThat(result.hasEvidence()).isFalse();
        assertThat(result.nextLevelAvailable()).isFalse();
        assertThat(result.content()).contains("没有检索到足够证据");
        verifyNoInteractions(model);
    }

    @Test void prioritizesHighestScoredTwoHopEvidenceForDfdProcessNamingHint() {
        String question = "数据流图中的加工应该如何规范命名？";
        PythonKnowledgeResponse first = new PythonKnowledgeResponse(
                question,
                List.of(),
                List.of(
                        new PythonTriple("数据流", "命名规则", "必须采用名词或名词短语", .71),
                        new PythonTriple("数据流", "定义", "数据路径", .55),
                        new PythonTriple("加工", "包含", "加工命名", .79),
                        new PythonTriple("数据流图DFD", "绘制注意事项2", "加工的命名", .78)
                ),
                "prompt1",
                true,
                "template"
        );
        PythonKnowledgeResponse expanded = new PythonKnowledgeResponse(
                question,
                List.of(),
                List.of(
                        new PythonTriple("数据流", "命名规则", "必须采用名词或名词短语", .71),
                        new PythonTriple("加工", "包含", "加工命名", .79),
                        new PythonTriple("加工的命名", "规则", "应使用动宾短语描述处理逻辑", .74),
                        new PythonTriple("加工命名", "语法结构", "必须采用动词+宾语的动宾短语形式", .68)
                ),
                "prompt2",
                true,
                "template"
        );
        when(knowledge.retrieve(eq(question), eq(List.of("数据流图DFD")), anyList(), anyList())).thenReturn(first);
        when(knowledge.retrieve(eq(question), argThat(list -> list.contains("加工命名")), anyList(), anyList())).thenReturn(expanded);

        var levelTwo = service.hint(new TutorHintRequest(question, 2));
        assertThat(levelTwo.evidence()).extracting(TutorHintResponse.HintEvidence::object)
                .contains("应使用动宾短语描述处理逻辑", "必须采用动词+宾语的动宾短语形式");
    }

    @Test void reusesRecentEvidenceAcrossHintLevelsForSameQuestion() {
        String question = "数据流图中的加工应该如何规范命名？";
        when(model.call(anyString(), anyString())).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage("请结合动词+宾语形式命名加工。")))));

        var levelOne = service.hint(new TutorHintRequest(question, 1, List.of("先修前置：需求分析"), List.of("需求分析"), List.of("数据流图")));
        // L1 completes one KnowledgeRetrievalEnhancer cycle (1-hop + bounded 2-hop expansion)
        verify(knowledge, times(2)).retrieve(eq(question), anyList(), anyList(), anyList());

        var levelTwo = service.hint(new TutorHintRequest(question, 2,
                List.of("先修前置：需求分析", question, "第1级学习提示：" + levelOne.content()),
                List.of("需求分析"), List.of("数据流图")));
        var levelThree = service.hint(new TutorHintRequest(question, 3,
                List.of("先修前置：需求分析", question, "第1级学习提示：" + levelOne.content(), "第2级学习提示：" + levelTwo.content()),
                List.of("需求分析"), List.of("数据流图")));

        assertThat(levelOne.hasEvidence()).isTrue();
        assertThat(levelTwo.hasEvidence()).isTrue();
        assertThat(levelThree.source()).isEqualTo("GRAPH_GROUNDED_MODEL");
        // L2 & L3 hit TutorHintService's cache with zero additional Python bridge calls
        verifyNoMoreInteractions(knowledge);
        verify(model, times(1)).call(anyString(), anyString());
    }

    @Test void prepareHintReusesEvidenceCacheAndBuildsGroundedPromptForLevelThree() {
        var prepared = service.prepareHint(new TutorHintRequest("加工如何命名", 3));
        assertThat(prepared.hasEvidence()).isTrue();
        assertThat(prepared.level()).isEqualTo(3);
        assertThat(prepared.source()).isEqualTo("GRAPH_GROUNDED_MODEL");
        assertThat(prepared.userPrompt()).contains("加工如何命名").contains("数据流图");
        assertThat(prepared.systemPrompt()).contains("只根据给出的课程证据");
        verifyNoInteractions(model);
    }

    @Test void streamLevelThreeUsesModelStreamWithoutCallingBlockingCall() {
        var c1 = new ChatResponse(List.of(new Generation(new AssistantMessage("加工应采用"))));
        var c2 = new ChatResponse(List.of(new Generation(new AssistantMessage("动宾短语命名。"))));
        when(model.streamWithMedia(anyString(), anyString(), eq(List.of())))
                .thenReturn(reactor.core.publisher.Flux.just(c1, c2));

        var prepared = service.prepareHint(new TutorHintRequest("加工如何命名", 3));
        var chunks = service.streamLevelThree(prepared).collectList().block(Duration.ofSeconds(5));
        assertThat(chunks).containsExactly("加工应采用", "动宾短语命名。");
        verify(model, never()).call(anyString(), anyString());
        verify(model).streamWithMedia(contains("数据流图"), contains("只根据给出的课程证据"), eq(List.of()));
    }
}
