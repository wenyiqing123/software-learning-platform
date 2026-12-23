package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;

import java.util.List;
import java.util.UUID;

/** Owns knowledge retrieval, prompt preparation and provenance construction. */
final class AnswerPreparationCoordinator {
    private final PythonKnowledgeClient knowledgeClient;
    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final PromptStrategy promptStrategy;
    private final AiModelClient defaultModel;
    private final AiModelClient dedicatedRankedModel;
    private final GroundedRankedAnswer dedicatedGroundedRanked;

    AnswerPreparationCoordinator(PythonKnowledgeClient knowledgeClient, PromptStrategy promptStrategy,
                                 AiModelClient defaultModel, AiModelClient dedicatedRankedModel,
                                 GroundedRankedAnswer dedicatedGroundedRanked) {
        this.knowledgeClient = knowledgeClient;
        this.retrievalEnhancer = new KnowledgeRetrievalEnhancer(knowledgeClient);
        this.promptStrategy = promptStrategy;
        this.defaultModel = defaultModel;
        this.dedicatedRankedModel = dedicatedRankedModel;
        this.dedicatedGroundedRanked = dedicatedGroundedRanked;
    }

    AnswerService.PreparedAnswer prepare(AnswerRequest request, AnswerSnapshot snapshot, String comparisonId) {
        if (request.mode().requiresRawOrder() && !snapshot.rawOrder()) throw AiFailure.ablationLimit();
        if (request.hasAttachments()) {
            String prompt = AttachmentPromptSupport.buildPrompt(request, snapshot.knowledge());
            if (request.hasLocalFiles()) {
                String localPrompt = AttachmentPromptSupport.prepareLocalFilesForAgent(request.localFiles());
                if (!localPrompt.isBlank()) {
                    prompt = prompt + "\n\n" + localPrompt;
                }
            }
            return prepared(request, prompt, snapshot, comparisonId, AttachmentPromptSupport.extractMedia(request));
        }
        String basePrompt = promptStrategy.build(request.mode(), request.effectiveQuestion(), snapshot.knowledge());
        if (request.hasLocalFiles()) {
            String localPrompt = AttachmentPromptSupport.prepareLocalFilesForAgent(request.localFiles());
            if (!localPrompt.isBlank()) {
                basePrompt = basePrompt + "\n\n" + localPrompt;
            }
        }
        return prepared(request, basePrompt, snapshot, comparisonId, List.of());
    }

    AnswerService.PreparedAnswer failurePrepared(AnswerRequest request, AnswerSnapshot snapshot, String comparisonId) {
        return prepared(request, "", snapshot, comparisonId, List.of());
    }

    String buildBasePrompt(QaMode mode, String question, PythonKnowledgeResponse knowledge) {
        return promptStrategy.build(mode, question, knowledge);
    }

    AnswerService.PreparedAnswer prepareWithPedagogicalInstruction(
            AnswerRequest request,
            AnswerSnapshot snapshot,
            String comparisonId,
            String cleanBasePrompt,
            String strategyInstruction
    ) {
        String combined = (strategyInstruction == null || strategyInstruction.isBlank())
                ? cleanBasePrompt
                : cleanBasePrompt + "\n\n" + strategyInstruction.strip();
        return prepared(request, combined, snapshot, comparisonId, List.of());
    }

    AnswerSnapshot retrieveSnapshot(AnswerRequest request, boolean rawOrder) {
        return retrieveSnapshot(request, rawOrder, !rawOrder);
    }

    AnswerSnapshot retrieveSnapshot(String question, boolean rawOrder) {
        // 实验对比与消融实验严格保持原始一跳/原始排序基线不变
        return retrieveSnapshot(new AnswerRequest(question, QaMode.RANKED), rawOrder, false);
    }

    private AnswerSnapshot retrieveSnapshot(AnswerRequest request, boolean rawOrder, boolean enhanceInteractive) {
        String question = request.effectiveQuestion();
        String query = !rawOrder && enhanceInteractive && !request.hasAttachments()
                ? WorkspaceArtifactIntent.toRetrievalQuery(question)
                : question;
        long startedAt = System.nanoTime();
        String retrievalId = UUID.randomUUID().toString();
        try {
            PythonKnowledgeResponse knowledge;
            if (rawOrder) {
                knowledge = knowledgeClient.retrieveUntruncated(question);
            } else if (enhanceInteractive) {
                knowledge = retrievalEnhancer.retrieve(
                        query, request.entities(), request.historyMessages(), request.historyEntities(), false);
            } else {
                knowledge = request.historyMessages().isEmpty() && request.historyEntities().isEmpty() && request.entities().isEmpty()
                        ? knowledgeClient.retrieve(query, List.of(), List.of())
                        : knowledgeClient.retrieve(query, request.entities(), request.historyMessages(), request.historyEntities());
            }
            if (knowledge == null) throw AiFailure.knowledge(null);
            return new AnswerSnapshot(knowledge, UUID.randomUUID().toString(), retrievalId,
                    AnswerService.elapsedMs(startedAt), null, rawOrder ? 0 : 20, rawOrder);
        } catch (RuntimeException exception) {
            AiFailure failure = exception instanceof AiFailure known ? known : AiFailure.knowledge(exception);
            return new AnswerSnapshot(null, null, retrievalId, AnswerService.elapsedMs(startedAt), failure,
                    rawOrder ? 0 : 20, rawOrder);
        }
    }

    AnswerService.PreparedAnswer matrixPrepared(String question, AnswerSnapshot snapshot,
                                                String comparisonId, QaMode mode, String variant,
                                                AiModelClient matrixModel) {
        AnswerRequest request = new AnswerRequest(question, mode);
        String prompt = promptStrategy.build(mode, question, snapshot.knowledge());
        ModelSettings modelSettings = matrixModel.settings();
        String systemVersion = mode == QaMode.RANKED ? GroundedRankedAnswer.VERSION : null;
        String source = mode == QaMode.DIRECT ? "QUESTION"
                : mode == QaMode.RANKED ? "PYTHON_ORIGINAL_PLUS_MODEL_EVIDENCE_SELECTION" : "JAVA_TRIPLES_V1";
        String order = mode == QaMode.DIRECT ? "NONE"
                : mode == QaMode.RANKED ? "PYTHON_ORIGINAL" : "PYTHON_RETURNED";
        var provenance = new AnswerResponse.Provenance(UUID.randomUUID().toString(), comparisonId,
                snapshot.evidenceId(), snapshot.retrievalId(), mode == QaMode.DIRECT ? "NOT_REQUESTED"
                : snapshot.knowledge().hasEvidence() ? "AVAILABLE" : "EMPTY", source,
                snapshot.knowledge() == null ? null : snapshot.knowledge().promptTemplate(), AnswerService.sha256(prompt),
                systemVersion, null, modelSettings.model(), modelSettings.temperature(), modelSettings.maxTokens(),
                mode == QaMode.DIRECT ? null : Math.max(1, knowledgeClient.spaceId()), mode == QaMode.DIRECT ? null : snapshot.topK(),
                mode == QaMode.DIRECT ? "NONE" : snapshot.rawOrder() ? "PYTHON_RAW" : "PYTHON_RETURNED",
                order, mode == QaMode.RANKED, snapshot.rawOrder() && snapshot.knowledge() != null);
        return new AnswerService.PreparedAnswer(request, prompt, snapshot.knowledge(), provenance, snapshot.retrievalMs());
    }

    private AnswerService.PreparedAnswer prepared(AnswerRequest request, String prompt,
                                                   AnswerSnapshot snapshot, String comparisonId,
                                                   List<org.springframework.ai.content.Media> media) {
        QaMode mode = request.mode();
        ModelSettings settings = defaultModel.settings();
        boolean direct = mode == QaMode.DIRECT;
        boolean hasAttachments = request.hasAttachments();
        boolean dedicatedRanked = mode == QaMode.RANKED && comparisonId == null && dedicatedGroundedRanked != null && !hasAttachments;
        String systemPromptVersion = ((comparisonId != null && mode == QaMode.RANKED) || dedicatedRanked) && !hasAttachments
                ? GroundedRankedAnswer.VERSION : null;
        String source = direct ? "QUESTION"
                : hasAttachments ? "ATTACHMENT_MULTIMODAL_V1"
                : dedicatedRanked ? "PYTHON_ORIGINAL_PLUS_QWEN_EVIDENCE_SELECTION"
                : systemPromptVersion != null ? "PYTHON_ORIGINAL_PLUS_EVIDENCE_SELECTION"
                : mode == QaMode.RANKED ? "PYTHON_ORIGINAL"
                : mode == QaMode.ABLATION_FLAT_TRIPLES ? "JAVA_LITERATURE_FLAT_V1"
                : mode == QaMode.ABLATION_KGCDP_GROUPED ? "JAVA_LITERATURE_KGCDP_V1"
                : mode == QaMode.HYBRID_KG_PASSAGE ? "JAVA_LITERATURE_HYBRID_V1"
                : mode.experimentOnly() ? "JAVA_FACTORIAL_V1" : "JAVA_TRIPLES_V1";
        String order = direct || hasAttachments ? "NONE" : mode == QaMode.RANKED ? "PYTHON_ORIGINAL"
                : mode == QaMode.ABLATION_SORTED_SCORED || mode == QaMode.ABLATION_WITHOUT_SCORE ? "SCORE_ASCENDING"
                : mode == QaMode.ABLATION_FLAT_TRIPLES ? "FLAT_UNGROUPED"
                : mode == QaMode.ABLATION_KGCDP_GROUPED ? "KGCDP_GROUPED_ORDERED"
                : mode == QaMode.HYBRID_KG_PASSAGE ? "KGCDP_GROUPED_DUAL_SOURCE"
                : snapshot.rawOrder() ? "PYTHON_RAW" : "PYTHON_RETURNED";
        boolean knowledgeSkipped = direct || (hasAttachments && request.question().isBlank());
        String evidenceStatus = knowledgeSkipped ? "NOT_REQUESTED"
                : snapshot.failure() != null ? "FAILED"
                : snapshot.knowledge() != null && snapshot.knowledge().hasEvidence() ? "AVAILABLE" : "EMPTY";
        ModelSettings generationSettings = dedicatedRankedModel == null || !dedicatedRanked
                ? settings : dedicatedRankedModel.settings();
        var provenance = new AnswerResponse.Provenance(UUID.randomUUID().toString(), comparisonId,
                snapshot.evidenceId(), snapshot.retrievalId(), evidenceStatus, source,
                snapshot.knowledge() == null ? null : snapshot.knowledge().promptTemplate(), AnswerService.sha256(prompt),
                systemPromptVersion, null, generationSettings.model(), generationSettings.temperature(),
                generationSettings.maxTokens(), knowledgeSkipped ? null : Math.max(1, knowledgeClient.spaceId()), direct ? null : snapshot.topK(),
                direct ? "NONE" : snapshot.rawOrder() ? "PYTHON_RAW" : "PYTHON_RETURNED", order,
                mode.injectsScores(), snapshot.rawOrder() && snapshot.knowledge() != null);
        return new AnswerService.PreparedAnswer(request, prompt, snapshot.knowledge(), provenance,
                mode == QaMode.DIRECT ? 0 : snapshot.retrievalMs(), media);
    }
}
