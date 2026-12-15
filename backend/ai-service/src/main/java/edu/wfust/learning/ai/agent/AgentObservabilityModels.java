package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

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
            long workspaceFileOperations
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
                long feynmanConvergedCount
        ) {
            this(totalRuns, successRuns, failedRuns, degradedRuns, avgDurationMs, p95DurationMs,
                    totalEstimatedTokens, socraticRuns, socraticRatio, feynmanRuns, feynmanConvergedCount,
                    0L, 0L, 0L);
        }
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
            String timestamp
    ) {
        public RecentTraceItem {
            delegatedAgents = delegatedAgents == null ? List.of() : List.copyOf(delegatedAgents);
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
            String generatedAt
    ) {
        public OverviewResponse {
            subAgents = subAgents == null ? List.of() : List.copyOf(subAgents);
            tools = tools == null ? List.of() : List.copyOf(tools);
            recentTraces = recentTraces == null ? List.of() : List.copyOf(recentTraces);
        }
    }
}
