package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;

/**
 * 原生管理端「智能体观测台」脱敏统计模型（严禁包含任何后台系统约束正文、学生原文、附件载荷或答案字段）。
 */
public final class AgentObservabilityModels {
    private AgentObservabilityModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuntimeHealth(
            boolean agentscopeEnabled,
            String sessionStoreMode,
            boolean studioEnabled,
            String studioStatus,
            boolean studioUrlConfigured,
            String studioProject,
            long droppedStudioReports,
            String lastStudioReportAt,
            String lastStudioErrorSummary
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SummaryMetrics(
            long totalRuns,
            long successRuns,
            long failedRuns,
            long degradedRuns,
            long avgDurationMs,
            long p95DurationMs,
            long totalEstimatedTokens,
            long socraticRuns,
            double socraticRatio,
            long feynmanRuns,
            long feynmanConvergedCount,
            long parallelFanoutRuns,
            long avgFanoutWallClockMs,
            long workspaceFileOperations,
            long routedRuns,
            long prunedToolCallsTotal,
            long planRuns,
            long ttftP50Ms,
            long ttftP95Ms
    ) {
        public SummaryMetrics(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long avgDurationMs,
                long p95DurationMs,
                long totalEstimatedTokens,
                long socraticRuns,
                double socraticRatio,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long avgFanoutWallClockMs,
                long workspaceFileOperations,
                long routedRuns,
                long prunedToolCallsTotal,
                long planRuns
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, avgDurationMs, p95DurationMs,
                    totalEstimatedTokens, socraticRuns, socraticRatio, feynmanRuns, feynmanConvergedCount,
                    parallelFanoutRuns, avgFanoutWallClockMs, workspaceFileOperations, routedRuns,
                    prunedToolCallsTotal, planRuns, 0L, 0L);
        }

        public SummaryMetrics(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long avgDurationMs,
                long p95DurationMs,
                long totalEstimatedTokens,
                long socraticRuns,
                double socraticRatio,
                long feynmanRuns,
                long feynmanConvergedCount,
                long parallelFanoutRuns,
                long avgFanoutWallClockMs,
                long workspaceFileOperations
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, avgDurationMs, p95DurationMs,
                    totalEstimatedTokens, socraticRuns, socraticRatio, feynmanRuns, feynmanConvergedCount,
                    parallelFanoutRuns, avgFanoutWallClockMs, workspaceFileOperations, 0L, 0L, 0L);
        }

        public SummaryMetrics(
                long totalRuns,
                long successRuns,
                long failedRuns,
                long degradedRuns,
                long avgDurationMs,
                long p95DurationMs,
                long totalEstimatedTokens,
                long socraticRuns,
                double socraticRatio,
                long feynmanRuns,
                long feynmanConvergedCount
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, avgDurationMs, p95DurationMs,
                    totalEstimatedTokens, socraticRuns, socraticRatio, feynmanRuns, feynmanConvergedCount,
                    0L, 0L, 0L, 0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntentStat(
            String intent,
            String displayLabel,
            long invocations
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SubAgentStat(
            String agentName,
            String displayLabel,
            long invocations
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolStat(
            String toolName,
            String displayLabel,
            long calls,
            long successCalls,
            long errorCalls,
            long blockedCalls,
            long askingCalls,
            double successRate,
            long avgDurationMs,
            long p95DurationMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HitlMetrics(
            long totalProposals,
            long pendingCount,
            long approvedCount,
            long rejectedCount,
            long expiredCount,
            long failedCount,
            double approvalRate
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecentTraceItem(
            String traceId,
            String anonSessionTag,
            String activityType,
            String engine,
            boolean socraticMode,
            List<String> delegatedAgents,
            int toolCount,
            long durationMs,
            long estimatedTokens,
            String status,
            String hitlActionType,
            String hitlOutcome,
            String timestamp,
            @JsonInclude(JsonInclude.Include.NON_NULL) String routedIntent,
            @JsonInclude(JsonInclude.Include.NON_NULL) String routeSource,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer prunedToolCount,
            @JsonInclude(JsonInclude.Include.NON_NULL) String planStatus,
            @JsonInclude(JsonInclude.Include.NON_NULL) String runId,
            @JsonInclude(JsonInclude.Include.NON_NULL) String stopReason,
            @JsonInclude(JsonInclude.Include.NON_NULL) String scaffoldTransition
    ) {
        public RecentTraceItem {
            delegatedAgents = delegatedAgents == null ? List.of() : List.copyOf(delegatedAgents);
        }

        public RecentTraceItem(
                String traceId,
                String anonSessionTag,
                String activityType,
                String engine,
                boolean socraticMode,
                List<String> delegatedAgents,
                int toolCount,
                long durationMs,
                long estimatedTokens,
                String status,
                String hitlActionType,
                String hitlOutcome,
                String timestamp,
                String routedIntent,
                String routeSource,
                Integer prunedToolCount,
                String planStatus,
                String runId,
                String stopReason
        ) {
            this(traceId, anonSessionTag, activityType, engine, socraticMode, delegatedAgents,
                    toolCount, durationMs, estimatedTokens, status, hitlActionType, hitlOutcome, timestamp,
                    routedIntent, routeSource, prunedToolCount, planStatus, runId, stopReason, null);
        }

        public RecentTraceItem(
                String traceId,
                String anonSessionTag,
                String activityType,
                String engine,
                boolean socraticMode,
                List<String> delegatedAgents,
                int toolCount,
                long durationMs,
                long estimatedTokens,
                String status,
                String hitlActionType,
                String hitlOutcome,
                String timestamp,
                String routedIntent,
                String routeSource,
                Integer prunedToolCount,
                String planStatus
        ) {
            this(traceId, anonSessionTag, activityType, engine, socraticMode, delegatedAgents,
                    toolCount, durationMs, estimatedTokens, status, hitlActionType, hitlOutcome, timestamp,
                    routedIntent, routeSource, prunedToolCount, planStatus, null, null);
        }

        public RecentTraceItem(
                String traceId,
                String anonSessionTag,
                String activityType,
                String engine,
                boolean socraticMode,
                List<String> delegatedAgents,
                int toolCount,
                long durationMs,
                long estimatedTokens,
                String status,
                String hitlActionType,
                String hitlOutcome,
                String timestamp
        ) {
            this(traceId, anonSessionTag, activityType, engine, socraticMode, delegatedAgents,
                    toolCount, durationMs, estimatedTokens, status, hitlActionType, hitlOutcome, timestamp,
                    null, null, null, null, null, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BulkheadDomainStat(
            String domain,
            String displayLabel,
            int maxConcurrent,
            int activeCount,
            int waiterCount,
            long acceptedCount,
            long rejectedCount,
            long p95WaitMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolGovernanceMetrics(
            long preValidationRejects,
            long transientErrors,
            long validationErrors,
            long fatalErrors,
            long retryAttempts,
            long retrySuccesses,
            long loopDetections,
            long circuitBreaks
    ) {
        public static ToolGovernanceMetrics empty() {
            return new ToolGovernanceMetrics(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContextOffloadMetrics(
            long offloadCount,
            long offloadReadCount,
            long totalOffloadedChars
    ) {
        public static ContextOffloadMetrics empty() {
            return new ContextOffloadMetrics(0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ContextCompactionMetrics(
            long triggeredCount,
            long droppedMessagesTotal,
            long charsBeforeTotal,
            long charsAfterTotal,
            long asyncRuns,
            long asyncSuccesses,
            long asyncFallbacks
    ) {
        public static ContextCompactionMetrics empty() {
            return new ContextCompactionMetrics(0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckpointSteerMetrics(
            long checkpointSaves,
            long steerAppendCount,
            long steerRedirectCount,
            long steerAbortCount,
            long resumeAttempts,
            long resumeSuccesses
    ) {
        public static CheckpointSteerMetrics empty() {
            return new CheckpointSteerMetrics(0L, 0L, 0L, 0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RuntimeResilienceMetrics(
            List<BulkheadDomainStat> bulkheads,
            Map<String, Long> stopReasons,
            ToolGovernanceMetrics toolGovernance,
            ContextOffloadMetrics contextOffload,
            CheckpointSteerMetrics checkpointAndSteer,
            @JsonInclude(JsonInclude.Include.NON_NULL) ContextCompactionMetrics contextCompaction
    ) {
        public RuntimeResilienceMetrics {
            bulkheads = bulkheads == null ? List.of() : List.copyOf(bulkheads);
            stopReasons = stopReasons == null ? Map.of() : Map.copyOf(stopReasons);
            toolGovernance = toolGovernance == null ? ToolGovernanceMetrics.empty() : toolGovernance;
            contextOffload = contextOffload == null ? ContextOffloadMetrics.empty() : contextOffload;
            checkpointAndSteer = checkpointAndSteer == null ? CheckpointSteerMetrics.empty() : checkpointAndSteer;
            contextCompaction = contextCompaction == null ? ContextCompactionMetrics.empty() : contextCompaction;
        }

        public RuntimeResilienceMetrics(
                List<BulkheadDomainStat> bulkheads,
                Map<String, Long> stopReasons,
                ToolGovernanceMetrics toolGovernance,
                ContextOffloadMetrics contextOffload,
                CheckpointSteerMetrics checkpointAndSteer
        ) {
            this(bulkheads, stopReasons, toolGovernance, contextOffload, checkpointAndSteer, ContextCompactionMetrics.empty());
        }

        public static RuntimeResilienceMetrics empty() {
            return new RuntimeResilienceMetrics(
                    List.of(),
                    Map.of(),
                    ToolGovernanceMetrics.empty(),
                    ContextOffloadMetrics.empty(),
                    CheckpointSteerMetrics.empty(),
                    ContextCompactionMetrics.empty()
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScaffoldingMetrics(
            long planningTurns,
            long monitoringTurns,
            long adjustingTurns,
            long fadedTurns,
            long automationBiasInterceptions,
            long completedPmaLoops,
            Map<String, Long> stageTransitions,
            long loadReducedTurns,
            long misconceptionTargetedTurns,
            long expertiseFastFadeTurns,
            double stallRecoveryRate,
            Map<String, Long> pedagogicalMoves,
            long selfBridgedLoops,
            long budgetBailoutLoops,
            long userDirectSkipLoops,
            double selfBridgedRate,
            double avgTurnsToConvergence
    ) {
        public ScaffoldingMetrics {
            stageTransitions = stageTransitions == null ? Map.of() : Map.copyOf(stageTransitions);
            pedagogicalMoves = pedagogicalMoves == null ? Map.of() : Map.copyOf(pedagogicalMoves);
        }

        public ScaffoldingMetrics(
                long planningTurns,
                long monitoringTurns,
                long adjustingTurns,
                long fadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops,
                Map<String, Long> stageTransitions,
                long loadReducedTurns,
                long misconceptionTargetedTurns,
                long expertiseFastFadeTurns,
                double stallRecoveryRate
        ) {
            this(planningTurns, monitoringTurns, adjustingTurns, fadedTurns, automationBiasInterceptions, completedPmaLoops,
                    stageTransitions, loadReducedTurns, misconceptionTargetedTurns, expertiseFastFadeTurns, stallRecoveryRate,
                    Map.of(), 0L, 0L, 0L, 0.0, 0.0);
        }

        public ScaffoldingMetrics(
                long planningTurns,
                long monitoringTurns,
                long adjustingTurns,
                long fadedTurns,
                long automationBiasInterceptions,
                long completedPmaLoops
        ) {
            this(planningTurns, monitoringTurns, adjustingTurns, fadedTurns, automationBiasInterceptions, completedPmaLoops,
                    Map.of(), 0L, 0L, 0L, 0.0, Map.of(), 0L, 0L, 0L, 0.0, 0.0);
        }

        public static ScaffoldingMetrics empty() {
            return new ScaffoldingMetrics(0L, 0L, 0L, 0L, 0L, 0L, Map.of(), 0L, 0L, 0L, 0.0, Map.of(), 0L, 0L, 0L, 0.0, 0.0);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FaithfulnessMetrics(
            long auditedRuns,
            long verifiedRuns,
            long cautionRuns,
            long contradictionAlertRuns,
            double avgSymbolicEntailment,
            double avgContradictionRate,
            double avgNetFidelity,
            double avgTripleCoverage,
            long directionInversionCount,
            long negationConflictCount,
            long qualifierOmittedCount,
            long unsupportedNumberCount,
            long cragCorrectCount,
            long cragAmbiguousCount,
            long cragIncorrectRewrittenCount,
            long cragIncorrectFallbackCount,
            long patchTriggeredCount,
            long patchEmittedCount
    ) {
        public FaithfulnessMetrics(
                long auditedRuns,
                long verifiedRuns,
                long cautionRuns,
                long contradictionAlertRuns,
                double avgSymbolicEntailment,
                double avgContradictionRate,
                double avgNetFidelity,
                double avgTripleCoverage,
                long directionInversionCount,
                long negationConflictCount,
                long qualifierOmittedCount,
                long unsupportedNumberCount
        ) {
            this(auditedRuns, verifiedRuns, cautionRuns, contradictionAlertRuns,
                    avgSymbolicEntailment, avgContradictionRate, avgNetFidelity, avgTripleCoverage,
                    directionInversionCount, negationConflictCount, qualifierOmittedCount, unsupportedNumberCount,
                    0L, 0L, 0L, 0L, 0L, 0L);
        }

        public static FaithfulnessMetrics empty() {
            return new FaithfulnessMetrics(0L, 0L, 0L, 0L, 0.0, 0.0, 0.0, 0.0, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CalibrationMetrics(
            long totalChecks,
            long correctCount,
            long illusionOfCompetenceCount,
            long underconfidentCount,
            double meanAbsoluteCalibrationError,
            double meanBrierScore,
            double overconfidenceRate
    ) {
        public static CalibrationMetrics empty() {
            return new CalibrationMetrics(0L, 0L, 0L, 0L, 0.0, 0.0, 0.0);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PedagogyLabStat(
            String labKey,
            String labLabel,
            long totalRuns,
            long passedRuns,
            long degradedRuns,
            double passRate,
            double avgScore,
            long avgDurationMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SemanticCacheMetrics(
            long hits,
            long misses,
            double hitRate
    ) {
        public static SemanticCacheMetrics empty() {
            return new SemanticCacheMetrics(0L, 0L, 0.0);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PedagogicalRubricMetrics(
            long auditedRuns,
            long passedRuns,
            double avgScore,
            double passRate,
            Map<String, Double> dimensionAverages
    ) {
        public PedagogicalRubricMetrics {
            dimensionAverages = dimensionAverages == null ? Map.of() : Map.copyOf(dimensionAverages);
        }

        public static PedagogicalRubricMetrics empty() {
            return new PedagogicalRubricMetrics(0L, 0L, 0.0, 0.0, Map.of());
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OverviewResponse(
            RuntimeHealth runtime,
            SummaryMetrics summary,
            List<SubAgentStat> subAgents,
            List<ToolStat> tools,
            HitlMetrics hitl,
            List<RecentTraceItem> recentTraces,
            String complianceNotice,
            String generatedAt,
            List<IntentStat> intents,
            @JsonInclude(JsonInclude.Include.NON_NULL) RuntimeResilienceMetrics runtimeResilience,
            @JsonInclude(JsonInclude.Include.NON_NULL) ScaffoldingMetrics scaffolding,
            @JsonInclude(JsonInclude.Include.NON_NULL) FaithfulnessMetrics faithfulness,
            @JsonInclude(JsonInclude.Include.NON_NULL) CalibrationMetrics calibration,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<PedagogyLabStat> pedagogyLabStats,
            @JsonInclude(JsonInclude.Include.NON_NULL) SemanticCacheMetrics semanticCache,
            @JsonInclude(JsonInclude.Include.NON_NULL) PedagogicalRubricMetrics pedagogicalRubric
    ) {
        public OverviewResponse {
            subAgents = subAgents == null ? List.of() : List.copyOf(subAgents);
            tools = tools == null ? List.of() : List.copyOf(tools);
            recentTraces = recentTraces == null ? List.of() : List.copyOf(recentTraces);
            intents = intents == null ? List.of() : List.copyOf(intents);
            pedagogyLabStats = pedagogyLabStats == null ? List.of() : List.copyOf(pedagogyLabStats);
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents,
                RuntimeResilienceMetrics runtimeResilience,
                ScaffoldingMetrics scaffolding,
                FaithfulnessMetrics faithfulness,
                CalibrationMetrics calibration,
                List<PedagogyLabStat> pedagogyLabStats
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents,
                    runtimeResilience, scaffolding, faithfulness, calibration, pedagogyLabStats, null, null);
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents,
                RuntimeResilienceMetrics runtimeResilience,
                ScaffoldingMetrics scaffolding,
                FaithfulnessMetrics faithfulness,
                CalibrationMetrics calibration
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents, runtimeResilience, scaffolding, faithfulness, calibration, List.of());
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents,
                RuntimeResilienceMetrics runtimeResilience,
                ScaffoldingMetrics scaffolding,
                FaithfulnessMetrics faithfulness
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents, runtimeResilience, scaffolding, faithfulness, null, List.of());
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents,
                RuntimeResilienceMetrics runtimeResilience,
                ScaffoldingMetrics scaffolding
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents, runtimeResilience, scaffolding, null, null, List.of());
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents,
                RuntimeResilienceMetrics runtimeResilience
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents, runtimeResilience, null, null, null, List.of());
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt,
                List<IntentStat> intents
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, intents, null, null, null, null, List.of());
        }

        public OverviewResponse(
                RuntimeHealth runtime,
                SummaryMetrics summary,
                List<SubAgentStat> subAgents,
                List<ToolStat> tools,
                HitlMetrics hitl,
                List<RecentTraceItem> recentTraces,
                String complianceNotice,
                String generatedAt
        ) {
            this(runtime, summary, subAgents, tools, hitl, recentTraces, complianceNotice, generatedAt, List.of(), null, null, null, null, List.of());
        }
    }
}
