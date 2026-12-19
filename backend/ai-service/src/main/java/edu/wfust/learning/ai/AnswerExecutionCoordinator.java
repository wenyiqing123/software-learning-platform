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
            1. 优先采用最直接回答问题的核心证据（定义、组成、机制、规则、区别与操作示例），忽略目录页码等无关背景；先用 1～2 句简明直接作答。
            2. 若某条证据同时带有前提条件、适用范围或限定说明，回答必须完整保留全部条件，严禁只截取一半。
            3. 面对“只要……就可以……吗？”或全称概括提问时，只要证据中存在额外限定条件，必须明确指出前置条件与适用边界，不要把局部条件说成充分条件。
            4. 仅依据已提供的课程证据回答，并在句末标注对应编号 `[序号]`；若某具体流程在证据中完全未记载，简短说明“现有课程证据未说明具体处理方式”即可，严禁编造原文未提及的结论。""".strip();

    private static final String STUDY_ARTIFACT_SYSTEM_MD = """
            你是严谨的高校计算机与软件工程课程学习助教。学生正在请求将当前课程知识点整理为结构化 Markdown 学习产物（如高频面试题清单、考前复习讲义或知识梳理）。
            请严格依据下方课程知识图谱证据，直接输出结构清晰的中文 Markdown 正文：
            1. 先给出 `#` 一级主题标题，再围绕给定课程证据整理 3～6 条高价值考点或高频面试题（含提问、核心解答要点与注意事项），每条知识点或面试题仅输出 1 次，严禁重复相同条目或重复行；
            2. 在对应句子末尾标注来源编号 `[序号]`（例如 `[1]`、`[3]`）；
            3. 只基于给定证据展开阐述，严禁编造未出现的细节，禁止输出无关拒答套话或冗长循环。""".strip();

    private static final String STUDY_ARTIFACT_SYSTEM_MMD = """
            你是高校计算机与软件工程课程助教。请严格依据下方课程知识图谱证据，直接输出一份清晰的 Mermaid 图表代码（优先使用 `flowchart TD` 或 `mindmap`），节点文案简明不重复并反映真实三元组关系；请用 ```mermaid 代码块包裹输出，不要输出无关客套话。""".strip();

    private static final String STUDY_ARTIFACT_SYSTEM_CSV = """
            你是高校计算机与软件工程课程助教。请严格依据下方课程知识图谱证据，直接输出标准 UTF-8 CSV 文本（首行为表头：`概念主题,考察维度,核心内容,参考证据编号`），每行对应一条去重后的知识点或复习题要点（严禁重复行），字段中如含逗号请用双引号包裹；请直接输出 CSV 内容或 ```csv 代码块，不要编造证据之外的数据。""".strip();

    private static final String STUDY_ARTIFACT_SYSTEM_TXT = """
            你是高校计算机与软件工程课程助教。请严格依据下方课程知识图谱证据，直接输出条理清晰的纯文本复习笔记（围绕核心证据整理 3～6 条不重复的考点与自查问题），在句末标注 `[序号]`，严禁重复行与证据外结论。""".strip();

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
        String question = prepared == null ? "" : prepared.request().question();
        var entities = prepared == null || prepared.knowledge() == null ? List.<edu.wfust.learning.ai.client.PythonEntity>of() : prepared.knowledge().entities();
        var artifactIntent = WorkspaceArtifactIntent.detect(question, entities);
        boolean studySynthesis = artifactIntent.isPresent() || WorkspaceArtifactIntent.isStudySynthesisRequest(question);

        String system;
        if (hasAttachments) {
            system = artifactIntent.map(intent -> AttachmentPromptSupport.ATTACHMENT_SYSTEM_PROMPT
                            + "\n补充输出要求：学生希望将整理结果保存为 " + intent.extension() + " 学习产物，请直接输出结构完整的对应格式正文，不要加入无关拒绝或寒暄语。")
                    .orElse(AttachmentPromptSupport.ATTACHMENT_SYSTEM_PROMPT);
        } else if (useBoundaryPrompt) {
            if (studySynthesis) {
                String ext = artifactIntent.map(WorkspaceArtifactIntent::extension).orElse(".md");
                system = switch (ext) {
                    case ".mmd" -> STUDY_ARTIFACT_SYSTEM_MMD;
                    case ".csv" -> STUDY_ARTIFACT_SYSTEM_CSV;
                    case ".txt" -> STUDY_ARTIFACT_SYSTEM_TXT;
                    default -> STUDY_ARTIFACT_SYSTEM_MD;
                };
            } else {
                system = INTERACTIVE_BOUNDARY_SYSTEM;
            }
        } else {
            system = null;
        }
        if (socraticMode) {
            system = system == null || system.isBlank()
                    ? SOCRATIC_FALLBACK_INSTRUCTION.strip()
                    : system + SOCRATIC_FALLBACK_INSTRUCTION;
        }
        boolean preferPrimarySubject = studySynthesis
                && !question.contains("对比")
                && !question.contains("区别");
        String basePrompt = useBoundaryPrompt
                ? buildInteractivePrompt(prepared, studySynthesis ? 10 : 8, preferPrimarySubject)
                : (prepared == null ? "" : prepared.prompt());
        String prompt = historyPrefix != null && !historyPrefix.isBlank()
                ? historyPrefix + "\n\n" + basePrompt
                : basePrompt;
        return new FallbackPromptPayload(prompt, system);
    }

    static String buildInteractivePrompt(AnswerService.PreparedAnswer prepared) {
        return buildInteractivePrompt(prepared, 8, false);
    }

    static String buildInteractivePrompt(AnswerService.PreparedAnswer prepared, int maxTriples) {
        return buildInteractivePrompt(prepared, maxTriples, false);
    }

    static String buildInteractivePrompt(
            AnswerService.PreparedAnswer prepared,
            int maxTriples,
            boolean preferPrimarySubject
    ) {
        var triples = prepared.knowledge().triples();
        int cap = Math.min(Math.max(1, maxTriples), triples.size());
        String primarySubject = null;
        if (preferPrimarySubject && !triples.isEmpty() && triples.getFirst().provenance() != null) {
            String candidate = triples.getFirst().provenance().subjectName();
            if (candidate != null && !candidate.isBlank()) {
                long matchCount = triples.stream()
                        .filter(t -> t.provenance() != null && candidate.equals(t.provenance().subjectName()))
                        .count();
                if (matchCount >= 2) {
                    primarySubject = candidate;
                }
            }
        }
        java.util.ArrayList<KnowledgePromptLinearizer.IndexedTriple> selected = new java.util.ArrayList<>();
        for (int i = 0; i < triples.size() && selected.size() < cap; i++) {
            var t = triples.get(i);
            if (primarySubject != null) {
                String subj = t.provenance() == null ? null : t.provenance().subjectName();
                if (!primarySubject.equals(subj)) {
                    continue;
                }
            }
            selected.add(new KnowledgePromptLinearizer.IndexedTriple(i + 1, t));
        }
        StringBuilder sb = new StringBuilder("课程证据（已按主题分组与认知顺序编排）：\n");
        sb.append(KnowledgePromptLinearizer.formatIndexedGroupedDualSource(
                prepared.request().question(), selected, true));
        sb.append("\n\n问题：").append(prepared.request().question());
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
