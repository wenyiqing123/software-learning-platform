package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import org.springframework.ai.chat.model.ChatResponse;
import reactor.core.publisher.Flux;

import java.util.List;

/** Owns model invocation, strategy dispatch and public response assembly. */
final class AnswerExecutionCoordinator {
    static final String ZERO_EVIDENCE_ANSWER = "当前内容在课程知识图谱中暂未查询到相关资料，为避免提供未经课程依据验证的信息，系统暂不直接生成解答。";
    static final String INTERACTIVE_BOUNDARY_SYSTEM = """
            你是严谨的高校计算机与软件工程课程助教。请严格仅依据下方按相关性从高到低排列的课程证据作答：
            1. 优先采用最直接回答问题的核心证据（优先看“说明”“处理逻辑”“定义”“规则”等），忽略编号、表字段明细、数据流平衡等无关背景；先用 1～2 句简明直接作答。
            2. 若某条证据同时带有主体限定和对象限定（例如“……的旅客，对……的航班进行……”），回答必须同时完整保留两边全部限定条件，严禁只截取一半而遗漏主体或对象前提。
            3. 面对“只要……就可以……吗？”“通过……就可以……任何……吗？”等以偏概全或全称概括提问时，只要证据中存在额外限定条件，必须明确回答“不能”或“不可以”，并指出被遗漏的限制条件（不要误答成“未说明具体处理方式”，也不要把前置条件错说成“充分条件”）。
            4. 仅当问题追问“未满足条件时系统会怎样处理/报错/跳转”等具体处理流程、且证据确实未记载时，直接回答“现有课程证据未说明具体处理方式”，严禁反推或编造“拒绝请求”“跳转登录”“无法订票”等原文未提及的结论。""".strip();

    private static final String SOCRATIC_FALLBACK_INSTRUCTION = """

            补充教学要求（苏格拉底启发模式）：先给出不超过两句的简要思路引导与 1 个关键追问，不要直接一次性抛出完整标准答案；若学生在附件中明确要求改写或整理文档，可先给出核心结构示例并追问其想强化的重点。""";

    private final AiModelClient modelClient;
    private final PromptStrategy promptStrategy;
    private final GroundedRankedAnswer groundedRanked;
    private final QaStrategySelector strategySelector;
    private final AiModelClient dedicatedRankedModel;
    private final GroundedRankedAnswer dedicatedGroundedRanked;
    private final AiModelClient matrixBaseModelClient;
    private final AiModelClient matrixAdapterModelClient;
    private final GroundedRankedAnswer matrixBaseGroundedAnswer;
    private final GroundedRankedAnswer matrixAdapterGroundedAnswer;

    AnswerExecutionCoordinator(AiModelClient modelClient, PromptStrategy promptStrategy,
                               GroundedRankedAnswer groundedRanked, QaStrategySelector strategySelector,
                               AiModelClient dedicatedRankedModel, GroundedRankedAnswer dedicatedGroundedRanked,
                               AiModelClient matrixBaseModelClient, AiModelClient matrixAdapterModelClient,
                               GroundedRankedAnswer matrixBaseGroundedAnswer,
                               GroundedRankedAnswer matrixAdapterGroundedAnswer) {
        this.modelClient = modelClient;
        this.promptStrategy = promptStrategy;
        this.groundedRanked = groundedRanked;
        this.strategySelector = strategySelector;
        this.dedicatedRankedModel = dedicatedRankedModel;
        this.dedicatedGroundedRanked = dedicatedGroundedRanked;
        this.matrixBaseModelClient = matrixBaseModelClient;
        this.matrixAdapterModelClient = matrixAdapterModelClient;
        this.matrixBaseGroundedAnswer = matrixBaseGroundedAnswer;
        this.matrixAdapterGroundedAnswer = matrixAdapterGroundedAnswer;
    }

    boolean usesDedicatedRankedModel(AnswerService.PreparedAnswer prepared) {
        return dedicatedGroundedRanked != null && prepared.request().mode() == QaMode.RANKED
                && prepared.provenance().comparisonId() == null
                && !prepared.request().hasAttachments();
    }

    /** 交互式问答在图谱 0 三元组命中时统一短路返回诚实提示，避免自由模型幻觉与专有模型报错中断。 */
    boolean isInteractiveZeroEvidence(AnswerService.PreparedAnswer prepared) {
        if (prepared == null || prepared.provenance().comparisonId() != null
                || prepared.request().mode() == QaMode.DIRECT
                || prepared.request().hasAttachments()) {
            return false;
        }
        PythonKnowledgeResponse knowledge = prepared.knowledge();
        return knowledge == null || !knowledge.hasEvidence()
                || knowledge.triples() == null || knowledge.triples().isEmpty();
    }

    AnswerResponse zeroEvidenceResponse(AnswerService.PreparedAnswer prepared) {
        return response(prepared, ZERO_EVIDENCE_ANSWER, prepared.retrievalMs(), 0L, null, null, null);
    }

    AnswerResponse execute(AnswerService.PreparedAnswer prepared, boolean tolerateFailure) {
        long startedAt = System.nanoTime();
        try {
            if (isInteractiveZeroEvidence(prepared)) {
                return zeroEvidenceResponse(prepared);
            }
            if (prepared.request().hasAttachments()) {
                QaExecutionStrategy.Outcome outcome = QaExecutionStrategy.Outcome.from(
                        modelClient.callWithMedia(prepared.prompt(), AttachmentPromptSupport.ATTACHMENT_SYSTEM_PROMPT, prepared.media()));
                long generationMs = AnswerService.elapsedMs(startedAt);
                return response(prepared, outcome.answer(), prepared.retrievalMs() + generationMs,
                        generationMs, outcome.usage(), outcome.failure(), outcome.grounding());
            }
            boolean dedicated = usesDedicatedRankedModel(prepared);
            AiModelClient generationModel = dedicated ? dedicatedRankedModel : modelClient;
            GroundedRankedAnswer generationGrounded = dedicated ? dedicatedGroundedRanked : groundedRanked;
            boolean grounded = (prepared.provenance().comparisonId() != null
                    && prepared.request().mode() == QaMode.RANKED) || dedicated;
            QaExecutionStrategy.Outcome outcome = strategySelector.select(prepared.request().mode(), grounded).execute(
                    new QaExecutionStrategy.Context(prepared.request().question(), prepared.knowledge(), prepared.prompt(),
                            generationModel, generationGrounded));
            long generationMs = AnswerService.elapsedMs(startedAt);
            return response(prepared, outcome.answer(), prepared.retrievalMs() + generationMs,
                    generationMs, outcome.usage(), outcome.failure(), outcome.grounding());
        } catch (RuntimeException exception) {
            AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.model(exception);
            if (!tolerateFailure) throw failure;
            long generationMs = AnswerService.elapsedMs(startedAt);
            return response(prepared, "", prepared.retrievalMs() + generationMs, generationMs, null, failure, null);
        }
    }

    private record FallbackPromptPayload(String prompt, String system) { }

    AnswerResponse executeInteractiveFallback(AnswerService.PreparedAnswer prepared,
                                            String historyPrefix, boolean socraticMode) {
        long startedAt = System.nanoTime();
        try {
            if (isInteractiveZeroEvidence(prepared)) {
                return zeroEvidenceResponse(prepared);
            }
            if (usesDedicatedRankedModel(prepared)) {
                return execute(prepared, false);
            }
            FallbackPromptPayload payload = buildFallbackPayload(prepared, historyPrefix, socraticMode);
            QaExecutionStrategy.Outcome outcome = QaExecutionStrategy.Outcome.from(
                    modelClient.callWithMedia(payload.prompt(), payload.system(),
                            prepared == null ? List.of() : prepared.media()));
            long generationMs = AnswerService.elapsedMs(startedAt);
            return response(prepared, outcome.answer(), prepared.retrievalMs() + generationMs,
                    generationMs, outcome.usage(), outcome.failure(), outcome.grounding());
        } catch (RuntimeException exception) {
            throw exception instanceof AiFailure known ? known : AiFailure.model(exception);
        }
    }

    Flux<ChatResponse> stream(AnswerService.PreparedAnswer prepared) {
        return streamInteractiveFallback(prepared, null, false);
    }

    Flux<ChatResponse> streamInteractiveFallback(AnswerService.PreparedAnswer prepared,
                                               String historyPrefix, boolean socraticMode) {
        FallbackPromptPayload payload = buildFallbackPayload(prepared, historyPrefix, socraticMode);
        return modelClient.streamWithMedia(payload.prompt(), payload.system(),
                prepared == null ? List.of() : prepared.media());
    }

    private FallbackPromptPayload buildFallbackPayload(AnswerService.PreparedAnswer prepared,
                                                       String historyPrefix, boolean socraticMode) {
        boolean hasAttachments = prepared != null && prepared.request().hasAttachments();
        boolean useBoundaryPrompt = prepared != null && prepared.provenance().comparisonId() == null
                && prepared.request().mode() == QaMode.RANKED && !hasAttachments
                && !isInteractiveZeroEvidence(prepared) && !usesDedicatedRankedModel(prepared);
        String system = hasAttachments
                ? AttachmentPromptSupport.ATTACHMENT_SYSTEM_PROMPT
                : (useBoundaryPrompt ? INTERACTIVE_BOUNDARY_SYSTEM : null);
        if (socraticMode) {
            system = system == null || system.isBlank()
                    ? SOCRATIC_FALLBACK_INSTRUCTION.strip()
                    : system + SOCRATIC_FALLBACK_INSTRUCTION;
        }
        String basePrompt = useBoundaryPrompt ? buildInteractivePrompt(prepared)
                : (prepared == null ? "" : prepared.prompt());
        String prompt = historyPrefix != null && !historyPrefix.isBlank()
                ? historyPrefix + "\n\n" + basePrompt
                : basePrompt;
        return new FallbackPromptPayload(prompt, system);
    }

    static String buildInteractivePrompt(AnswerService.PreparedAnswer prepared) {
        var triples = prepared.knowledge().triples();
        int limit = Math.min(8, triples.size());
        StringBuilder sb = new StringBuilder("课程证据（按相关性从高到低）：\n");
        for (int i = 0; i < limit; i++) {
            var t = triples.get(i);
            sb.append('[').append(i + 1).append("] ")
                    .append(t.subject()).append(" -[").append(t.predicate()).append("]-> ")
                    .append(t.object()).append('\n');
        }
        sb.append("\n问题：").append(prepared.request().question());
        return sb.toString();
    }

    AnswerResponse completed(AnswerService.PreparedAnswer prepared, String answer, long totalMs,
                             long generationMs, AnswerResponse.TokenUsage usage) {
        return response(prepared, answer, totalMs, generationMs, usage, null, null);
    }

    AnswerResponse failure(AnswerService.PreparedAnswer prepared, AiFailure failure, long generationMs) {
        return response(prepared, "", prepared.retrievalMs() + generationMs, generationMs, null, failure, null);
    }

    AnswerResponse executeMatrix(AnswerService.PreparedAnswer prepared, String variant, boolean tolerateFailure) {
        long startedAt = System.nanoTime();
        try {
            if (prepared.request().mode() == QaMode.RANKED) {
                var outcome = matrixGrounded(variant).execute(prepared.request().question(), prepared.knowledge(), prepared.prompt());
                return matrixResponse(prepared, outcome.answer(), AnswerService.elapsedMs(startedAt), outcome.usage(), outcome.failure(), outcome.trace(), variant);
            }
            ChatResponse response = matrixClient(variant).call(prepared.prompt());
            String answer = response.getResult().getOutput().getText();
            return matrixResponse(prepared, answer == null ? "" : answer, AnswerService.elapsedMs(startedAt),
                    AnswerResponse.TokenUsage.from(response), null, null, variant);
        } catch (RuntimeException exception) {
            AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.model(exception);
            if (!tolerateFailure) throw failure;
            return matrixResponse(prepared, "", AnswerService.elapsedMs(startedAt), null, failure, null, variant);
        }
    }

    AnswerResponse matrixError(AnswerService.PreparedAnswer prepared, AiFailure failure, long generationMs, String variant) {
        return matrixResponse(prepared, "", generationMs, null, failure, null, variant);
    }

    private AiModelClient matrixClient(String variant) { return "BASE".equals(variant) ? matrixBaseModelClient : matrixAdapterModelClient; }
    private GroundedRankedAnswer matrixGrounded(String variant) { return "BASE".equals(variant) ? matrixBaseGroundedAnswer : matrixAdapterGroundedAnswer; }

    private AnswerResponse response(AnswerService.PreparedAnswer prepared, String answer, long totalMs, long generationMs,
                                    AnswerResponse.TokenUsage usage, AiFailure failure, GroundedRankedAnswer.Trace grounding) {
        PythonKnowledgeResponse knowledge = prepared.knowledge();
        var provenance = withGenerationPromptHash(prepared.provenance(), grounding);
        return new AnswerResponse(prepared.request().question(), prepared.request().mode(), answer,
                knowledge == null ? List.of() : knowledge.entities(),
                knowledge == null ? List.of() : promptStrategy.orderedTriples(prepared.request().mode(), knowledge.triples()),
                knowledge != null && knowledge.hasEvidence(), totalMs, prepared.prompt(),
                failure == null ? null : failure.getMessage(), provenance,
                new AnswerResponse.Timings(prepared.retrievalMs(), generationMs, totalMs), usage,
                failure == null ? null : failure.code(), grounding);
    }

    private AnswerResponse matrixResponse(AnswerService.PreparedAnswer prepared, String answer, long generationMs,
                                          AnswerResponse.TokenUsage usage, AiFailure failure,
                                          GroundedRankedAnswer.Trace grounding, String variant) {
        PythonKnowledgeResponse knowledge = prepared.knowledge();
        var provenance = withGenerationPromptHash(prepared.provenance(), grounding);
        String method = prepared.request().mode().name();
        String key = "QWEN_" + variant + "_" + method;
        return new AnswerResponse(prepared.request().question(), prepared.request().mode(), answer,
                knowledge == null ? List.of() : knowledge.entities(),
                knowledge == null ? List.of() : promptStrategy.orderedTriples(prepared.request().mode(), knowledge.triples()),
                knowledge != null && knowledge.hasEvidence(), prepared.retrievalMs() + generationMs, prepared.prompt(),
                failure == null ? null : failure.getMessage(), provenance,
                new AnswerResponse.Timings(prepared.retrievalMs(), generationMs, prepared.retrievalMs() + generationMs), usage,
                failure == null ? null : failure.code(), grounding, "QWEN_MATRIX", variant, key);
    }

    private AnswerResponse.Provenance withGenerationPromptHash(AnswerResponse.Provenance provenance,
                                                               GroundedRankedAnswer.Trace grounding) {
        if (grounding == null || grounding.generationSystemPromptSha256() == null) return provenance;
        return new AnswerResponse.Provenance(provenance.runId(), provenance.comparisonId(), provenance.evidenceId(), provenance.retrievalId(),
                provenance.evidenceStatus(), provenance.promptSource(), provenance.promptTemplate(), provenance.promptSha256(),
                provenance.systemPromptVersion(), grounding.generationSystemPromptSha256(), provenance.model(), provenance.temperature(),
                provenance.maxTokens(), provenance.spaceId(), provenance.topK(), provenance.returnedTripleOrder(), provenance.promptOrder(),
                provenance.scoresInPrompt(), provenance.rawOrderAvailable());
    }
}
