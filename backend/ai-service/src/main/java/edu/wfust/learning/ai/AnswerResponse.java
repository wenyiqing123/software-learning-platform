package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.AgentExecutionModels;
import edu.wfust.learning.ai.agent.HitlProposalModels;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels;
import edu.wfust.learning.common.pedagogy.PedagogicalRubricAuditor;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.model.ChatResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                             List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                             String prompt, String error, Provenance provenance, Timings timings,
                             TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                             String experimentType, String modelVariant, String resultKey,
                             Boolean knowledgeMatched,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String engine,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean socraticMode,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<AgentExecutionModels.AgentTraceStep> agentTrace,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<HitlProposalModels.HitlProposalView> hitlProposals,
                             @JsonInclude(JsonInclude.Include.NON_NULL) TutorIntentModels.IntentRouteView intentRoute,
                             @JsonInclude(JsonInclude.Include.NON_NULL) TutorPlanModels.ExecutionPlanView executionPlan,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String runId,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String finalLoopState,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String stopReason,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Integer checkpointCount,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean resumable,
                             @JsonInclude(JsonInclude.Include.NON_NULL) MetacognitiveScaffoldModels.MetacognitiveScaffoldView metacognitiveScaffold,
                             @JsonInclude(JsonInclude.Include.NON_NULL) FaithfulnessAuditView faithfulnessAudit,
                             @JsonInclude(JsonInclude.Include.NON_NULL) FaithfulnessPatchView faithfulnessPatch,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Boolean semanticCacheHit,
                             @JsonInclude(JsonInclude.Include.NON_NULL) PedagogicalRubricView pedagogicalRubric,
                             @JsonInclude(JsonInclude.Include.NON_NULL) List<FullTextEvidenceView> fullTextEvidence) {
    public AnswerResponse {
        entities = entities == null ? List.of() : List.copyOf(entities);
        triples = triples == null ? List.of() : List.copyOf(triples);
        if (knowledgeMatched == null) {
            knowledgeMatched = hasEvidence && !triples.isEmpty();
        }
        agentTrace = agentTrace == null ? null : List.copyOf(agentTrace);
        hitlProposals = hitlProposals == null ? null : List.copyOf(hitlProposals);
        fullTextEvidence = fullTextEvidence == null ? null : List.copyOf(fullTextEvidence);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals,
                          TutorIntentModels.IntentRouteView intentRoute,
                          TutorPlanModels.ExecutionPlanView executionPlan,
                          String runId, String finalLoopState, String stopReason,
                          Integer checkpointCount, Boolean resumable,
                          MetacognitiveScaffoldModels.MetacognitiveScaffoldView metacognitiveScaffold,
                          FaithfulnessAuditView faithfulnessAudit,
                          FaithfulnessPatchView faithfulnessPatch) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, intentRoute, executionPlan,
                runId, finalLoopState, stopReason, checkpointCount, resumable, metacognitiveScaffold,
                faithfulnessAudit, faithfulnessPatch, null, null, null);
    }

    public AnswerResponse withSemanticCacheHit(Boolean hit) {
        return new AnswerResponse(question, mode, answer, entities, triples, hasEvidence, latencyMs,
                prompt, error, provenance, timings, usage, errorCode, grounding,
                experimentType, modelVariant, resultKey, knowledgeMatched, engine, socraticMode,
                agentTrace, hitlProposals, intentRoute, executionPlan, runId, finalLoopState,
                stopReason, checkpointCount, resumable, metacognitiveScaffold, faithfulnessAudit,
                faithfulnessPatch, hit, pedagogicalRubric, fullTextEvidence);
    }

    public AnswerResponse withOnlineAudits(PedagogicalRubricView rubric, List<FullTextEvidenceView> evidence) {
        return new AnswerResponse(question, mode, answer, entities, triples, hasEvidence, latencyMs,
                prompt, error, provenance, timings, usage, errorCode, grounding,
                experimentType, modelVariant, resultKey, knowledgeMatched, engine, socraticMode,
                agentTrace, hitlProposals, intentRoute, executionPlan, runId, finalLoopState,
                stopReason, checkpointCount, resumable, metacognitiveScaffold, faithfulnessAudit,
                faithfulnessPatch, semanticCacheHit, rubric,
                (evidence == null || evidence.isEmpty()) ? null : evidence);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals,
                          TutorIntentModels.IntentRouteView intentRoute,
                          TutorPlanModels.ExecutionPlanView executionPlan,
                          String runId, String finalLoopState, String stopReason,
                          Integer checkpointCount, Boolean resumable,
                          MetacognitiveScaffoldModels.MetacognitiveScaffoldView metacognitiveScaffold,
                          FaithfulnessAuditView faithfulnessAudit) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, intentRoute, executionPlan,
                runId, finalLoopState, stopReason, checkpointCount, resumable, metacognitiveScaffold,
                faithfulnessAudit, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals,
                          TutorIntentModels.IntentRouteView intentRoute,
                          TutorPlanModels.ExecutionPlanView executionPlan,
                          String runId, String finalLoopState, String stopReason,
                          Integer checkpointCount, Boolean resumable,
                          MetacognitiveScaffoldModels.MetacognitiveScaffoldView metacognitiveScaffold) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, intentRoute, executionPlan,
                runId, finalLoopState, stopReason, checkpointCount, resumable, metacognitiveScaffold, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals,
                          TutorIntentModels.IntentRouteView intentRoute,
                          TutorPlanModels.ExecutionPlanView executionPlan,
                          String runId, String finalLoopState, String stopReason,
                          Integer checkpointCount, Boolean resumable) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, intentRoute, executionPlan,
                runId, finalLoopState, stopReason, checkpointCount, resumable, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals,
                          TutorIntentModels.IntentRouteView intentRoute,
                          TutorPlanModels.ExecutionPlanView executionPlan) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, intentRoute, executionPlan,
                null, null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace,
                          List<HitlProposalModels.HitlProposalView> hitlProposals) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, hitlProposals, null, null,
                null, null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched, String engine, Boolean socraticMode,
                          List<AgentExecutionModels.AgentTraceStep> agentTrace) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, engine, socraticMode, agentTrace, null, null, null,
                null, null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey,
                          Boolean knowledgeMatched) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                knowledgeMatched, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, null, null, mode == null ? null : mode.name(),
                hasEvidence && triples != null && !triples.isEmpty(), null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                hasEvidence && triples != null && !triples.isEmpty(), null, null, null, null, null, null,
                null, null, null, null, null, null, null);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ClaimVerdictView(
            int claimIndex,
            String claimText,
            String status,
            List<Integer> citedIndices,
            Integer matchedTripleIndex,
            List<String> issueFlags,
            String reason
    ) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FaithfulnessAuditView(
            String riskLevel,
            double symbolicEntailment,
            double contradictionRate,
            double netFidelity,
            double tripleCoverage,
            Double qualifierPreservation,
            int totalClaims,
            int supportedClaims,
            int partialClaims,
            int unsupportedClaims,
            int contradictedClaims,
            List<String> warningSummaries,
            List<ClaimVerdictView> claimVerdicts
    ) {
        public static FaithfulnessAuditView from(FaithfulnessModels.FaithfulnessAuditReport report) {
            if (report == null) {
                return null;
            }
            List<ClaimVerdictView> sortedTop6 = new ArrayList<>(report.claimVerdicts()).stream()
                    .sorted(Comparator.comparingInt((FaithfulnessModels.ClaimVerdict v) -> statusPriority(v.status()))
                            .thenComparingInt(FaithfulnessModels.ClaimVerdict::claimIndex))
                    .limit(6)
                    .map(v -> new ClaimVerdictView(
                            v.claimIndex(),
                            v.claimText(),
                            v.status(),
                            v.citedIndices(),
                            v.matchedTripleIndex(),
                            v.issueFlags(),
                            v.reason()
                    ))
                    .toList();
            return new FaithfulnessAuditView(
                    report.riskLevel(),
                    report.symbolicEntailment(),
                    report.contradictionRate(),
                    report.netFidelity(),
                    report.tripleCoverage(),
                    report.qualifierPreservation(),
                    report.totalClaims(),
                    report.supportedClaims(),
                    report.partialClaims(),
                    report.unsupportedClaims(),
                    report.contradictedClaims(),
                    report.warningSummaries(),
                    sortedTop6
            );
        }

        public Map<String, Object> toSseMap(String traceId) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("traceId", traceId == null ? "" : traceId);
            map.put("riskLevel", riskLevel);
            map.put("symbolicEntailment", symbolicEntailment);
            map.put("contradictionRate", contradictionRate);
            map.put("netFidelity", netFidelity);
            map.put("tripleCoverage", tripleCoverage);
            if (qualifierPreservation != null) {
                map.put("qualifierPreservation", qualifierPreservation);
            }
            map.put("totalClaims", totalClaims);
            map.put("supportedClaims", supportedClaims);
            map.put("partialClaims", partialClaims);
            map.put("unsupportedClaims", unsupportedClaims);
            map.put("contradictedClaims", contradictedClaims);
            map.put("warningSummaries", warningSummaries);
            map.put("claimVerdicts", claimVerdicts);
            return map;
        }

        private static int statusPriority(String status) {
            if (FaithfulnessModels.STATUS_CONTRADICTED.equals(status)) return 0;
            if (FaithfulnessModels.STATUS_UNSUPPORTED.equals(status)) return 1;
            if (FaithfulnessModels.STATUS_PARTIAL.equals(status)) return 2;
            return 3;
        }
    }

    public record FaithfulnessPatchView(
            String status,
            String triggerReason,
            String summary,
            String suggestedRevision,
            List<String> correctedClaims,
            List<Integer> citedIndices,
            long generatedMs,
            boolean modelAssisted
    ) {
        public FaithfulnessPatchView {
            status = status == null || status.isBlank() ? "READY" : status;
            triggerReason = triggerReason == null ? "" : triggerReason;
            summary = summary == null ? "" : summary;
            suggestedRevision = suggestedRevision == null ? "" : suggestedRevision;
            correctedClaims = correctedClaims == null ? List.of() : List.copyOf(correctedClaims);
            citedIndices = citedIndices == null ? List.of() : List.copyOf(citedIndices);
        }

        public Map<String, Object> toSseMap(String traceId) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("traceId", traceId == null ? "" : traceId);
            map.put("status", status);
            map.put("triggerReason", triggerReason);
            map.put("summary", summary);
            map.put("suggestedRevision", suggestedRevision);
            map.put("correctedClaims", correctedClaims);
            map.put("citedIndices", citedIndices);
            map.put("generatedMs", generatedMs);
            map.put("modelAssisted", modelAssisted);
            return map;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PedagogicalDimensionView(String code, String label, int score, int maxScore) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PedagogicalRubricView(
            int overallScore,
            boolean passed,
            String coachingHint,
            List<PedagogicalDimensionView> dimensions
    ) {
        public PedagogicalRubricView {
            dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
        }

        public static PedagogicalRubricView from(PedagogicalRubricAuditor.RubricAuditResult result) {
            if (result == null) {
                return null;
            }
            List<PedagogicalDimensionView> dims = result.dimensions() == null
                    ? List.of()
                    : result.dimensions().stream()
                    .map(d -> new PedagogicalDimensionView(d.code(), d.label(), d.score(), d.maxScore()))
                    .toList();
            return new PedagogicalRubricView(result.overallScore(), result.passed(), result.coachingHint(), dims);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record FullTextEvidenceView(
            String docType,
            String docTypeLabel,
            String title,
            String snippet,
            double score
    ) { }

    public record Provenance(String runId, String comparisonId, String evidenceId, String retrievalId,
                             String evidenceStatus, String promptSource, String promptTemplate, String promptSha256,
                             String systemPromptVersion, String systemPromptSha256,
                             String model, double temperature, int maxTokens, Integer spaceId, Integer topK,
                             String returnedTripleOrder, String promptOrder, boolean scoresInPrompt,
                             boolean rawOrderAvailable) { }
    public record Timings(long retrievalMs, long generationMs, long totalMs) { }
    public record TokenUsage(Integer promptTokens, Integer completionTokens, Integer totalTokens) {
        public static TokenUsage from(ChatResponse response) {
            if (response == null || response.getMetadata() == null) return null;
            var usage = response.getMetadata().getUsage();
            if (usage == null || usage instanceof EmptyUsage) return null;
            if (usage.getPromptTokens() == null && usage.getCompletionTokens() == null && usage.getTotalTokens() == null) return null;
            return new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
        }
    }
}
