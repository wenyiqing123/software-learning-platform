package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.AgentExecutionModels;
import edu.wfust.learning.ai.agent.HitlProposalModels;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonTriple;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.model.ChatResponse;
import java.util.List;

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
                             @JsonInclude(JsonInclude.Include.NON_NULL) MetacognitiveScaffoldModels.MetacognitiveScaffoldView metacognitiveScaffold) {
    public AnswerResponse {
        entities = entities == null ? List.of() : List.copyOf(entities);
        triples = triples == null ? List.of() : List.copyOf(triples);
        if (knowledgeMatched == null) {
            knowledgeMatched = hasEvidence && !triples.isEmpty();
        }
        agentTrace = agentTrace == null ? null : List.copyOf(agentTrace);
        hitlProposals = hitlProposals == null ? null : List.copyOf(hitlProposals);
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
                runId, finalLoopState, stopReason, checkpointCount, resumable, null);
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
                null, null, null, null, null, null);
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
                null, null, null, null, null, null);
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
                null, null, null, null, null, null);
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
                null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, null, null, mode == null ? null : mode.name(),
                hasEvidence && triples != null && !triples.isEmpty(), null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

    public AnswerResponse(String question, QaMode mode, String answer, List<PythonEntity> entities,
                          List<PythonTriple> triples, boolean hasEvidence, long latencyMs,
                          String prompt, String error, Provenance provenance, Timings timings,
                          TokenUsage usage, String errorCode, GroundedRankedAnswer.Trace grounding,
                          String experimentType, String modelVariant, String resultKey) {
        this(question, mode, answer, entities, triples, hasEvidence, latencyMs, prompt, error, provenance,
                timings, usage, errorCode, grounding, experimentType, modelVariant, resultKey,
                hasEvidence && triples != null && !triples.isEmpty(), null, null, null, null, null, null,
                null, null, null, null, null, null);
    }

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
