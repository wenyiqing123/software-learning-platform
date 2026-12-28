package edu.wfust.learning.ai.agent.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 迹驱动智能体确定性黄金集离线回归评测（Golden Eval Harness）响应模型。
 */
public final class GoldenEvalModels {
    private GoldenEvalModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CaseFailureDetail(
            String caseId,
            String suiteKey,
            String description,
            String expected,
            String actual
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SuiteEvalMetrics(
            String suiteKey,
            String suiteLabel,
            String primaryMetricLabel,
            int totalCases,
            int passedCases,
            double accuracy,
            double precision,
            double recall,
            double f1Score,
            long durationMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoldenEvalReport(
            String benchmarkVersion,
            String evaluatedAt,
            int totalCases,
            int passedCases,
            double passRate,
            double macroF1,
            long durationMs,
            List<SuiteEvalMetrics> suites,
            List<CaseFailureDetail> failures
    ) {
        public GoldenEvalReport {
            suites = suites == null ? List.of() : List.copyOf(suites);
            failures = failures == null ? List.of() : List.copyOf(failures);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GoldenEvalEnvelope(
            boolean available,
            GoldenEvalReport report
    ) {
        public static GoldenEvalEnvelope empty() {
            return new GoldenEvalEnvelope(false, null);
        }
    }
}
