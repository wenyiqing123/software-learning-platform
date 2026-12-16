package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.*;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentCaptor.forClass;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnswerServiceTest {
    private final PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
    private final ChatModel model = mock(ChatModel.class);
    private final List<Prompt> submitted = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final JsonMapper json = JsonMapper.builder().build();
    private final ComparisonExecutor comparisons = new ComparisonExecutor(java.time.Duration.ofSeconds(150));
    @org.junit.jupiter.api.AfterEach void closeComparisons() { comparisons.close(); }
    private AnswerService service;
    private final PythonKnowledgeResponse evidence = new PythonKnowledgeResponse("question", List.of(),
            List.of(new PythonTriple("raw first", "rel", "high", 0.9),
                    new PythonTriple("raw second", "rel", "low", 0.1)),
            "  ORIGINAL {json: [1, 2]}\n问题：question\n  ", true, "make_qa4ft.prompt_template");

    @BeforeEach
    void setUp() {
        when(model.getOptions()).thenReturn(ChatOptions.builder().model("fixed-model")
                .temperature(0.2).maxTokens(128).build());
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            submitted.add(invocation.getArgument(0));
            Prompt prompt = invocation.getArgument(0);
            String system = prompt.getInstructions().getFirst().getText();
            String answer = system.contains("[EVIDENCE_SELECTION_V1]")
                    ? "{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T1\"]}"
                    : system.contains("[GROUNDED_ANSWER_V3]") ? "{\"answer\":\"raw firstrel：high。\",\"usedIds\":[\"T1\"]}" : "answer";
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))),
                    ChatResponseMetadata.builder().model("fixed-model").usage(new DefaultUsage(12, 4, 16)).build());
        });
        when(knowledge.retrieve(anyString(), anyList(), anyList())).thenReturn(evidence);
        var client = new AiModelClient(new ModelSettings("https://provider.example/v1", "test-key",
                "fixed-model", 0.2, 128, java.time.Duration.ofSeconds(2)), model);
        service = new AnswerService(client, knowledge, new PromptStrategy(json), comparisons, new GroundedRankedAnswer(client, json));
    }

    @Test
    void directBypassesPythonAndSendsTheExactQuestion() {
        AnswerResponse response = service.answer(new AnswerRequest("原始 {question}\n", QaMode.DIRECT));
        assertThat(response.answer()).isEqualTo("answer");
        assertThat(response.entities()).isEmpty();
        assertThat(response.triples()).isEmpty();
        assertThat(response.hasEvidence()).isFalse();
        assertThat(submitted.getFirst().getInstructions().getFirst().getText()).isEqualTo("原始 {question}\n");
        verifyNoInteractions(knowledge);
    }

    @Test
    void interactiveFollowupPassesHistoryToPythonAndLeavesRankedPromptVerbatim() {
        when(knowledge.retrieve(eq("question"), anyList(), anyList(), anyList())).thenReturn(evidence);
        AnswerRequest request = new AnswerRequest("question", QaMode.RANKED,
                List.of("需求分析的文档有哪些"), List.of("需求分析"));
        AnswerResponse result = service.answer(request);
        verify(knowledge).retrieve("question", List.of(), request.historyMessages(), request.historyEntities());
        assertThat(result.prompt()).isEqualTo(evidence.prompt());
        assertThat(submitted.getFirst().getInstructions().getFirst().getText()).isEqualTo(evidence.prompt());
    }

    @Test
    void directWithHistoryStillBypassesPythonAndUsesOnlyTheQuestion() {
        service.answer(new AnswerRequest("question", QaMode.DIRECT, List.of("prior"), List.of("entity")));
        verifyNoInteractions(knowledge);
        assertThat(submitted.getFirst().getInstructions().getFirst().getText()).isEqualTo("question");
    }

    @Test
    void dedicatedRankedModelOnlyHandlesInteractiveRankedAndRecordsItsActualModel() {
        ChatModel rankedChatModel = mock(ChatModel.class);
        when(rankedChatModel.getOptions()).thenReturn(ChatOptions.builder().model("qwen35-ranked-lora")
                .temperature(0.0).maxTokens(512).build());
        when(rankedChatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            String system = prompt.getInstructions().getFirst().getText();
            String answer = system.contains("[EVIDENCE_SELECTION_V1]")
                    ? "{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T1\"]}"
                    : "{\"answer\":\"raw firstrel：high。\",\"usedIds\":[\"T1\"]}";
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))),
                    ChatResponseMetadata.builder().model("qwen35-ranked-lora")
                            .usage(new DefaultUsage(10, 6, 16)).build());
        });
        AiModelClient rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1",
                "qwen-secret", "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), rankedChatModel);
        AnswerService dedicatedService = new AnswerService(modelClient(), knowledge,
                new PromptStrategy(json), comparisons, new GroundedRankedAnswer(modelClient(), json),
                new GroundedRankedAnswer(rankedClient, json), rankedClient);

        AnswerResponse response = dedicatedService.answer(new AnswerRequest("question", QaMode.RANKED));

        assertThat(response.answer()).isEqualTo("raw firstrel：high。");
        assertThat(response.provenance().model()).isEqualTo("qwen35-ranked-lora");
        assertThat(response.provenance().systemPromptVersion()).isEqualTo(GroundedRankedAnswer.VERSION);
        assertThat(response.grounding()).isNotNull();
        verify(rankedChatModel, times(2)).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    @Test
    void dedicatedRankedModelDoesNotReceiveDirectTriplesOrComparisonRequests() {
        ChatModel rankedChatModel = mock(ChatModel.class);
        AiModelClient rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1",
                "qwen-secret", "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), rankedChatModel);
        AnswerService dedicatedService = new AnswerService(modelClient(), knowledge,
                new PromptStrategy(json), comparisons, new GroundedRankedAnswer(modelClient(), json),
                new GroundedRankedAnswer(rankedClient, json), rankedClient);

        dedicatedService.answer(new AnswerRequest("question", QaMode.DIRECT));
        dedicatedService.answer(new AnswerRequest("question", QaMode.TRIPLES));
        List<AnswerResponse> compared = dedicatedService.compare("question");

        assertThat(compared).extracting(AnswerResponse::mode)
                .containsExactly(QaMode.DIRECT, QaMode.TRIPLES, QaMode.RANKED);
        assertThat(compared).allSatisfy(result ->
                assertThat(result.provenance().model()).isEqualTo("fixed-model"));
        verifyNoInteractions(rankedChatModel);
        assertThat(submitted).hasSize(6);
        assertThat(submitted).allSatisfy(prompt ->
                assertThat(prompt.getOptions().getModel()).isEqualTo("fixed-model"));
    }

    @Test
    void dedicatedRankedModelFailureDoesNotSilentlyFallBackToTheDefaultModel() {
        ChatModel rankedChatModel = mock(ChatModel.class);
        when(rankedChatModel.call(any(Prompt.class))).thenThrow(new IllegalStateException("Qwen unavailable"));
        AiModelClient rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1",
                "qwen-secret", "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), rankedChatModel);
        AnswerService dedicatedService = new AnswerService(modelClient(), knowledge,
                new PromptStrategy(json), comparisons, new GroundedRankedAnswer(modelClient(), json),
                new GroundedRankedAnswer(rankedClient, json), rankedClient);

        AnswerResponse response = dedicatedService.answer(new AnswerRequest("question", QaMode.RANKED));

        assertThat(response.answer()).isEmpty();
        assertThat(response.errorCode()).isNotBlank();
        assertThat(response.provenance().model()).isEqualTo("qwen35-ranked-lora");
        verify(rankedChatModel).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    @Test
    void qwenMatrixRunsSixModelMethodPairsWithOneSharedGraphSnapshot() {
        ChatModel baseChat = mock(ChatModel.class);
        ChatModel loraChat = mock(ChatModel.class);
        when(baseChat.getOptions()).thenReturn(ChatOptions.builder().model("qwen35-base").temperature(0.0).maxTokens(512).build());
        when(loraChat.getOptions()).thenReturn(ChatOptions.builder().model("qwen35-ranked-lora").temperature(0.0).maxTokens(512).build());
        configureMatrixChat(baseChat, "qwen35-base", "base answer");
        configureMatrixChat(loraChat, "qwen35-ranked-lora", "lora answer");

        var base = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1", "qwen-secret",
                "qwen35-base", 0, 512, java.time.Duration.ofSeconds(2)), baseChat);
        var lora = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1", "qwen-secret",
                "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), loraChat);
        var settings = new RankedModelSettings(true, "http://127.0.0.1:8998/v1", "qwen-secret",
                "qwen35-ranked-lora", "qwen35-base", 0, 512, java.time.Duration.ofSeconds(2), true);
        service.setRankedModelSettings(settings);
        service.setMatrixBaseModelClient(base);
        service.setMatrixAdapterModelClient(lora);
        service.setMatrixBaseGroundedAnswer(new GroundedRankedAnswer(base, json));
        service.setMatrixAdapterGroundedAnswer(new GroundedRankedAnswer(lora, json));

        var results = service.compareQwenMatrix("question");

        assertThat(results).hasSize(6);
        assertThat(results).extracting(AnswerResponse::resultKey).containsExactly(
                "QWEN_BASE_DIRECT", "QWEN_BASE_TRIPLES", "QWEN_BASE_RANKED",
                "QWEN_LORA_DIRECT", "QWEN_LORA_TRIPLES", "QWEN_LORA_RANKED");
        assertThat(results).extracting(AnswerResponse::experimentType).containsOnly("QWEN_MATRIX");
        assertThat(results.subList(0, 3)).allSatisfy(result ->
                assertThat(result.provenance().model()).isEqualTo("qwen35-base"));
        assertThat(results.subList(3, 6)).allSatisfy(result ->
                assertThat(result.provenance().model()).isEqualTo("qwen35-ranked-lora"));
        assertThat(results.stream().map(r -> r.provenance().comparisonId()).distinct()).hasSize(1);
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNull());
        verify(knowledge, times(1)).retrieve(eq("question"), anyList(), anyList());
        verify(baseChat, times(4)).call(any(Prompt.class));
        verify(loraChat, times(4)).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    private static void configureMatrixChat(ChatModel chat, String modelName, String plainAnswer) {
        when(chat.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            String system = prompt.getInstructions().getFirst().getText();
            String answer = system.contains("[EVIDENCE_SELECTION_V1]")
                    ? "{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T1\"]}"
                    : system.contains("[GROUNDED_ANSWER_V3]")
                    ? "{\"answer\":\"raw firstrel：high。\",\"usedIds\":[\"T1\"]}"
                    : plainAnswer;
            return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))),
                    ChatResponseMetadata.builder().model(modelName).usage(new DefaultUsage(10, 5, 15)).build());
        });
    }

    private AiModelClient modelClient() {
        return new AiModelClient(new ModelSettings("https://provider.example/v1", "test-key",
                "fixed-model", 0.2, 128, java.time.Duration.ofSeconds(2)), model);
    }

    @Test
    void compareRetrievesExactlyOnceAndSharesEvidenceAndGenerationOptions() {
        PythonKnowledgeResponse changed = new PythonKnowledgeResponse("question", List.of(),
                List.of(new PythonTriple("different", "rel", "evidence", 0.5)), "OTHER PROMPT", true, "other");
        when(knowledge.retrieve(anyString(), anyList(), anyList())).thenReturn(evidence, changed);
        List<AnswerResponse> results = service.compare("question");
        assertThat(results).extracting(AnswerResponse::mode).containsExactly(QaMode.DIRECT, QaMode.TRIPLES, QaMode.RANKED);
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNull());
        assertThat(results.get(1).triples()).isEqualTo(evidence.triples());
        assertThat(results.get(2).triples()).isEqualTo(evidence.triples());
        assertThat(results.get(2).prompt()).isEqualTo(evidence.prompt());
        assertThat(submitted).hasSize(4).allSatisfy(prompt -> {
            assertThat(prompt.getOptions().getModel()).isEqualTo("fixed-model");
            assertThat(prompt.getOptions().getTemperature()).isEqualTo(0.2);
            assertThat(prompt.getOptions().getMaxTokens()).isEqualTo(128);
        });
        verify(knowledge, times(1)).retrieve(eq("question"), anyList(), anyList());
    }

    @Test
    void rankedComparisonUsesHiddenVersionedSystemMessageAndKeepsOriginalPythonPrompt() {
        List<AnswerResponse> results = service.compare("question");
        AnswerResponse ranked = results.get(2);
        Prompt rankedRequest = submitted.stream()
                .filter(prompt -> prompt.getInstructions().stream().anyMatch(message ->
                        message instanceof UserMessage && message.getText().equals(evidence.prompt())))
                .findFirst().orElseThrow();

        assertThat(ranked.prompt()).isEqualTo(evidence.prompt());
        assertThat(rankedRequest.getInstructions()).hasSize(2);
        assertThat(rankedRequest.getInstructions().get(0)).isInstanceOf(SystemMessage.class);
        assertThat(rankedRequest.getInstructions().get(0).getText())
                .contains("选定的课程证据", "raw first", "high").doesNotContain("动宾短语", "动词+宾语");
        assertThat(rankedRequest.getInstructions().get(1)).isInstanceOf(UserMessage.class);
        assertThat(rankedRequest.getInstructions().get(1).getText()).isEqualTo(evidence.prompt());

        var provenance = json.valueToTree(ranked).path("provenance");
        assertThat(provenance.path("promptSource").asText()).isEqualTo("PYTHON_ORIGINAL_PLUS_EVIDENCE_SELECTION");
        assertThat(provenance.path("systemPromptVersion").asText()).isEqualTo("ranked-grounded-v3");
        assertThat(provenance.path("systemPromptSha256").asText()).hasSize(64);
    }

    @Test
    void pythonFailureStillProducesDirectAndTwoSafeErrorsFromOneAttempt() {
        when(knowledge.retrieve(anyString(), anyList(), anyList()))
                .thenThrow(new IllegalStateException("upstream body sk-test-sensitive"));
        List<AnswerResponse> results = service.compare("question");
        assertThat(results.getFirst().answer()).isEqualTo("answer");
        assertThat(results.getFirst().error()).isNull();
        assertThat(results.subList(1, 3)).allSatisfy(result -> {
            assertThat(result.error()).isNotBlank().doesNotContain("sk-test-sensitive", "upstream body");
            assertThat(result.answer()).isEmpty();
        });
        assertThat(submitted).hasSize(1);
        verify(knowledge, times(1)).retrieve(eq("question"), anyList(), anyList());
    }

    @Test
    void rankedComparisonSelectsDirectEvidenceInsteadOfTrustingTheHighestScoreAndRecordsBothCalls() {
        when(model.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            submitted.add(prompt);
            String system = prompt.getInstructions().getFirst().getText();
            String text = system.contains("[EVIDENCE_SELECTION_V1]")
                    ? "{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T2\"]}"
                    : prompt.getInstructions().getLast().getText().equals(evidence.prompt())
                    ? "{\"answer\":\"raw secondrel：low。\",\"usedIds\":[\"T2\"]}" : "answer";
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))),
                    ChatResponseMetadata.builder().usage(new DefaultUsage(12, 4, 16)).build());
        });

        var result = service.compare("question").get(2);
        assertThat(result.error()).isNull();
        assertThat(result.answer()).isEqualTo("raw secondrel：low。");
        var tree = json.valueToTree(result);
        assertThat(tree.path("grounding").path("selectedIds").get(0).asText()).isEqualTo("T2");
        assertThat(tree.path("grounding").path("candidates")).hasSize(2);
        assertThat(tree.path("grounding").path("modelCallCount").asInt()).isEqualTo(2);
        assertThat(tree.path("grounding").path("selectionRawResponse").asText()).contains("T2");
        assertThat(tree.path("grounding").path("generationRawResponse").asText()).contains("raw second");
        assertThat(result.usage().totalTokens()).isEqualTo(32);
    }

    @Test
    void rankedPromptIncludingWhitespaceAndBracesIsVerbatimAtModelBoundary() {
        AnswerResponse result = service.answer(new AnswerRequest("question", QaMode.RANKED));
        assertThat(result.prompt()).isEqualTo(evidence.prompt());
        assertThat(submitted.getFirst().getInstructions()).hasSize(1);
        assertThat(submitted.getFirst().getInstructions().getFirst().getText()).isEqualTo(evidence.prompt());
    }

    @Test
    void resultIncludesServerProvenanceTimingsAndAvailableUsage() {
        List<AnswerResponse> results = service.compare("question");
        var direct = json.valueToTree(results.getFirst());
        var triples = json.valueToTree(results.get(1));
        var ranked = json.valueToTree(results.get(2));
        assertThat(direct.path("provenance").path("model").asText()).isEqualTo("fixed-model");
        assertThat(direct.path("provenance").path("evidenceId").isNull()).isTrue();
        assertThat(triples.path("provenance").path("evidenceId").asText()).isNotBlank()
                .isEqualTo(ranked.path("provenance").path("evidenceId").asText());
        assertThat(direct.path("provenance").path("comparisonId").asText()).isNotBlank()
                .isEqualTo(triples.path("provenance").path("comparisonId").asText());
        assertThat(ranked.path("usage").path("promptTokens").asInt()).isEqualTo(24);
        assertThat(ranked.path("usage").path("completionTokens").asInt()).isEqualTo(8);
        assertThat(ranked.path("usage").path("totalTokens").asInt()).isEqualTo(32);
        assertThat(ranked.path("timings").has("retrievalMs")).isTrue();
        assertThat(ranked.path("timings").has("generationMs")).isTrue();
    }

    @Test
    void optionalAblationsUseOneRawSnapshotAndVaryOnlyOrderAndScore() {
        when(knowledge.retrieveUntruncated(eq("question"))).thenReturn(evidence);
        List<AnswerResponse> results = service.compare("question", true);
        assertThat(results).extracting(AnswerResponse::mode).containsExactly(QaMode.DIRECT, QaMode.TRIPLES,
                QaMode.RANKED, QaMode.ABLATION_SORTED_SCORED, QaMode.ABLATION_WITHOUT_SCORE,
                QaMode.ABLATION_WITHOUT_SORT, QaMode.ABLATION_WITHOUT_SORT_AND_SCORE);
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNull());
        assertThat(results.get(2).prompt()).isEqualTo(evidence.prompt());
        assertThat(results.subList(1, 7)).allSatisfy(result -> {
            assertThat(result.triples()).containsExactlyInAnyOrderElementsOf(evidence.triples());
            assertThat(json.valueToTree(result).path("provenance").path("topK").asInt()).isZero();
        });
        String sortedScored = results.get(3).prompt();
        String sortedUnscored = results.get(4).prompt();
        String rawScored = results.get(5).prompt();
        String rawUnscored = results.get(6).prompt();
        assertThat(sortedScored.indexOf("raw second")).isLessThan(sortedScored.indexOf("raw first"));
        assertThat(sortedUnscored.indexOf("raw second")).isLessThan(sortedUnscored.indexOf("raw first"));
        assertThat(rawScored.indexOf("raw first")).isLessThan(rawScored.indexOf("raw second"));
        assertThat(rawUnscored.indexOf("raw first")).isLessThan(rawUnscored.indexOf("raw second"));
        assertThat(sortedScored).contains("0.9", "0.1");
        assertThat(rawScored).contains("0.9", "0.1");
        assertThat(sortedUnscored).doesNotContain("0.9", "0.1");
        assertThat(rawUnscored).doesNotContain("0.9", "0.1");
        verify(knowledge, times(1)).retrieveUntruncated("question");
        verify(knowledge, never()).retrieve(anyString(), anyList(), anyList());
    }

    @Test
    void interactiveEndpointsRejectExperimentModesBeforeAnyUpstreamWork() {
        assertThatThrownBy(() -> service.answer(new AnswerRequest("question", QaMode.ABLATION_WITHOUT_SORT)))
                .isInstanceOf(AiFailure.class).hasMessageContaining("includeAblations");
        verifyNoInteractions(knowledge);
        assertThat(submitted).isEmpty();
    }

    @Test
    void modelFailureRetainsRetrievedEvidenceAndPromptWithoutExposingProviderBody() {
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException("Bearer sk-test-sensitive"));
        List<AnswerResponse> results = service.compare("question");
        assertThat(results).allSatisfy(result -> assertThat(result.error()).isNotBlank().doesNotContain("sk-test-sensitive"));
        assertThat(results.get(2).triples()).isEqualTo(evidence.triples());
        assertThat(results.get(2).prompt()).isEqualTo(evidence.prompt());
    }

    @Test
    void rankedZeroTripleResponseExposesEmptyTriplesAndKnowledgeMatchedFalseWithoutSystemPromptLeak() {
        PythonKnowledgeResponse emptyKnowledge = new PythonKnowledgeResponse(
                "量子计算如何重构软件生命周期？",
                List.of(),
                List.of(),
                "  ",
                false,
                "make_qa4ft.prompt_template"
        );
        when(knowledge.retrieve(eq("量子计算如何重构软件生命周期？"), anyList(), anyList())).thenReturn(emptyKnowledge);

        AnswerResponse response = service.answer(new AnswerRequest("量子计算如何重构软件生命周期？", QaMode.RANKED));

        assertThat(response.triples()).isEmpty();
        assertThat(response.hasEvidence()).isFalse();
        assertThat(response.knowledgeMatched()).isFalse();
        assertThat(response.answer()).isNotBlank();
        var serialized = json.valueToTree(response).toString();
        assertThat(serialized).contains("\"knowledgeMatched\":false");
        assertThat(serialized).doesNotContain("[EVIDENCE_SELECTION_V1]", "[GROUNDED_ANSWER_V3]");
    }

    @Test
    void dedicatedRankedZeroTripleShortCircuitsWithoutModelCallOrInsufficientError() {
        ChatModel rankedChatModel = mock(ChatModel.class);
        AiModelClient rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1",
                "qwen-secret", "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), rankedChatModel);
        AnswerService dedicatedService = new AnswerService(modelClient(), knowledge,
                new PromptStrategy(json), comparisons, new GroundedRankedAnswer(modelClient(), json),
                new GroundedRankedAnswer(rankedClient, json), rankedClient);
        PythonKnowledgeResponse emptyKnowledge = new PythonKnowledgeResponse(
                "领域事件与集成事件该如何选型？", List.of(), List.of(), "  ", false, "make_qa4ft.prompt_template");
        when(knowledge.retrieve(eq("领域事件与集成事件该如何选型？"), anyList(), anyList())).thenReturn(emptyKnowledge);

        AnswerResponse response = dedicatedService.answer(new AnswerRequest("领域事件与集成事件该如何选型？", QaMode.RANKED));

        assertThat(response.error()).isNull();
        assertThat(response.errorCode()).isNull();
        assertThat(response.knowledgeMatched()).isFalse();
        assertThat(response.triples()).isEmpty();
        assertThat(response.answer()).contains("暂未查询到相关资料");
        verifyNoInteractions(rankedChatModel, model);
    }

    @Test
    void attachmentRequestBypassesZeroEvidenceAndDedicatedRankedAndPassesMedia() {
        ChatModel rankedChatModel = mock(ChatModel.class);
        AiModelClient rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1",
                "qwen-secret", "qwen35-ranked-lora", 0, 512, java.time.Duration.ofSeconds(2)), rankedChatModel);
        AnswerService dedicatedService = new AnswerService(modelClient(), knowledge,
                new PromptStrategy(json), comparisons, new GroundedRankedAnswer(modelClient(), json),
                new GroundedRankedAnswer(rankedClient, json), rankedClient);

        var attachment = new AnswerRequest.AttachmentInput(
                "att-1",
                "实验报告模板——计算机组成原理.docx",
                "word",
                "docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "实验一：数据通路与控制器设计。",
                null
        );
        var imageAttachment = new AnswerRequest.AttachmentInput(
                "att-2",
                "架构截图.png",
                "image",
                "png",
                "image/png",
                "架构说明",
                "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        );
        var request = new AnswerRequest("", QaMode.RANKED, List.of(), List.of(), List.of(),
                List.of(attachment, imageAttachment));

        AnswerResponse response = dedicatedService.answer(request);

        assertThat(response.answer()).isEqualTo("answer");
        assertThat(response.provenance().model()).isEqualTo("fixed-model");
        assertThat(response.provenance().promptSource()).isEqualTo("ATTACHMENT_MULTIMODAL_V1");
        verifyNoInteractions(rankedChatModel, knowledge);
        assertThat(submitted.getFirst().getInstructions()).hasSize(2);
        assertThat(submitted.getFirst().getInstructions().getFirst())
                .isInstanceOf(org.springframework.ai.chat.messages.SystemMessage.class);
        assertThat(((org.springframework.ai.chat.messages.SystemMessage) submitted.getFirst().getInstructions().getFirst()).getText())
                .contains("untrusted_attachment_content");
        UserMessage submittedUserMessage = (UserMessage) submitted.getFirst().getInstructions().getLast();
        assertThat(submittedUserMessage.getText()).contains("实验报告模板——计算机组成原理.docx", "数据通路与控制器设计", "架构说明");
        assertThat(submittedUserMessage.getMedia()).hasSize(1);
        assertThat(submittedUserMessage.getMedia().getFirst().getMimeType().toString()).isEqualTo("image/png");
    }

    @Test
    void oversizedAttachmentTextIsHeadTailBoundedAnd413MapsToClearPromptTooLongFailure() {
        String longDoc = "头部需求说明。".repeat(300) + "中段细节。".repeat(1500) + "尾部总结结论。".repeat(200);
        var largeAttachment = new AnswerRequest.AttachmentInput(
                "att-big", "完整实验指导书.pdf", "pdf", "pdf", "application/pdf", longDoc, null);
        var request = new AnswerRequest("请总结文档重点", QaMode.RANKED, List.of(), List.of(), List.of(),
                List.of(largeAttachment));

        String builtPrompt = AttachmentPromptSupport.buildPrompt(request, null);
        assertThat(builtPrompt.length()).isLessThan(5_500);
        assertThat(builtPrompt).contains("头部需求说明", "尾部总结结论", "已精简中间部分");

        AiFailure mapped413 = AiFailure.model(new RuntimeException("413: prompt exceeds the configured token limit"));
        assertThat(mapped413.code()).isEqualTo("AI_PROMPT_TOO_LONG");
        assertThat(mapped413.getMessage()).contains("超出模型单次处理上限");
    }

    @Test
    void agentScopeSyncFallsBackToToollessForAttachmentWhenToolsUnsupported() {
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("bridge temporarily offline", null));
        var settings = new ModelSettings("http://127.0.0.1:8998/v1", "local-key", "qwen35-base",
                0.2, 1024, java.time.Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        props.setFallbackToToollessOnUnsupportedTools(true);
        var agentCalls = new java.util.concurrent.atomic.AtomicInteger();
        io.agentscope.core.model.Model toolRejectingModel = new io.agentscope.core.model.Model() {
            @Override
            public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                agentCalls.incrementAndGet();
                return reactor.core.publisher.Flux.error(new IllegalStateException(
                        "400 invalid_request_error: only one text completion without tools is supported"));
            }
            @Override public String getModelName() { return "qwen35-base"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(knowledge);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props,
                edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, toolRejectingModel),
                enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        var attachment = new AnswerRequest.AttachmentInput(
                "att-1", "test.txt", "text", "txt", "text/plain", "原文档：索引优化说明", null);
        AnswerRequest request = new AnswerRequest(
                "将文档内容修改成mysql相关的面试题",
                QaMode.RANKED,
                List.of(),
                List.of(),
                List.of("上一轮讨论过索引"),
                List.of(attachment),
                "sync-sess-1",
                true
        );

        AnswerResponse first = service.answer(request, "42", "Bearer stu");
        assertThat(first.answer()).isEqualTo("answer");
        assertThat(first.prompt()).isNull();
        assertThat(first.engine()).isEqualTo("agentscope-v3-toolless-fallback");
        assertThat(first.socraticMode()).isTrue();
        assertThat(first.agentTrace()).singleElement()
                .satisfies(step -> assertThat(step.agentName()).isEqualTo("TutorFallback"));
        assertThat(agentCalls.get()).isEqualTo(1);

        AnswerResponse second = service.answer(request, "42", "Bearer stu");
        assertThat(second.answer()).isEqualTo("answer");
        assertThat(second.prompt()).isNull();
        assertThat(agentCalls.get()).isEqualTo(1);
    }

    @Test
    void agentScopeSyncWrapsUnexpectedModelErrorAsModelFailure() {
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList())).thenReturn(evidence);
        var settings = new ModelSettings("https://provider.example/v1", "test-key", "deepseek-chat",
                0.2, 512, java.time.Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        io.agentscope.core.model.Model badRequestModel = new io.agentscope.core.model.Model() {
            @Override
            public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return reactor.core.publisher.Flux.error(new IllegalStateException(
                        "400 invalid_request_error: bad parameter top_p"));
            }
            @Override public String getModelName() { return "deepseek-chat"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(knowledge);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props,
                edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, badRequestModel),
                enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        assertThatThrownBy(() -> service.answer(new AnswerRequest("question", QaMode.RANKED), "42", "Bearer stu"))
                .isInstanceOf(AiFailure.class)
                .satisfies(err -> assertThat(((AiFailure) err).code()).isEqualTo("MODEL_REQUEST_INVALID"));
    }
}
