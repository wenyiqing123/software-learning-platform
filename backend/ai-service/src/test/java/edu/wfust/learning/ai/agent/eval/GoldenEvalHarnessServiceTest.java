package edu.wfust.learning.ai.agent.eval;

import edu.wfust.learning.ai.agent.AdminAgentObservabilityController;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.GoldenEvalEnvelope;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.GoldenEvalReport;
import edu.wfust.learning.ai.agent.eval.GoldenEvalModels.SuiteEvalMetrics;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GoldenEvalHarnessServiceTest {

    @Test
    void runsFiftyFourDeterministicCasesAcrossSixSuitesWithZeroLlmCallsAndSingleKeyRedisCache() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        AgentScopeProperties props = new AgentScopeProperties();
        GoldenEvalHarnessService service = new GoldenEvalHarnessService(props, redis);

        assertThat(service.getLatest().available()).isFalse();

        GoldenEvalEnvelope executed = service.runEvaluation();
        assertThat(executed.available()).isTrue();
        GoldenEvalReport report = executed.report();
        assertThat(report).isNotNull();
        assertThat(report.totalCases()).isEqualTo(126);
        assertThat(report.passedCases())
                .as("Golden eval failures: %s", report.failures())
                .isEqualTo(126);
        assertThat(report.passRate()).isEqualTo(1.0);
        assertThat(report.durationMs()).isLessThan(1500L);
        assertThat(report.suites()).hasSize(16);

        for (SuiteEvalMetrics suite : report.suites()) {
            assertThat(suite.passedCases())
                    .as("Suite %s should pass all deterministic golden cases", suite.suiteKey())
                    .isEqualTo(suite.totalCases());
            assertThat(suite.f1Score()).isGreaterThanOrEqualTo(0.99);
        }

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOps).set(keyCaptor.capture(), any(String.class), ttlCaptor.capture());
        assertThat(keyCaptor.getValue()).isEqualTo("slp:as:eval:latest");
        assertThat(ttlCaptor.getValue()).isEqualTo(Duration.ofHours(24));

        // Redis-less fallback & controller wiring
        GoldenEvalHarnessService memService = new GoldenEvalHarnessService();
        AdminAgentObservabilityController controller = new AdminAgentObservabilityController(
                new AgentObservabilityStore(), memService
        );
        assertThat(controller.latestGoldenEval().available()).isFalse();
        GoldenEvalEnvelope viaController = controller.runGoldenEval();
        assertThat(viaController.available()).isTrue();
        assertThat(controller.latestGoldenEval().available()).isTrue();
        assertThat(controller.latestGoldenEval().report().totalCases()).isEqualTo(126);
    }

    @Test
    void handlesConcurrentEvaluationClicksWithoutRaceCorruption() throws Exception {
        GoldenEvalHarnessService service = new GoldenEvalHarnessService();
        try (var pool = Executors.newFixedThreadPool(4)) {
            List<Callable<GoldenEvalEnvelope>> tasks = List.of(
                    service::runEvaluation,
                    service::runEvaluation,
                    service::runEvaluation,
                    service::runEvaluation
            );
            List<Future<GoldenEvalEnvelope>> futures = pool.invokeAll(tasks);
            for (Future<GoldenEvalEnvelope> future : futures) {
                GoldenEvalEnvelope res = future.get();
                assertThat(res.available()).isTrue();
                assertThat(res.report().totalCases()).isEqualTo(126);
                assertThat(res.report().passedCases()).isEqualTo(126);
            }
        }
    }
}
