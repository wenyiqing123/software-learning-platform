package edu.wfust.learning.ai;

import edu.wfust.learning.common.TraceHeaders;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import java.time.Duration;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class ComparisonExecutorTest {
    @Test
    void propagatesAndRestoresCallerMdcAcrossCompareWorkerThreads() throws Exception {
        try (ComparisonExecutor executor = new ComparisonExecutor(Duration.ofSeconds(10))) {
            MDC.put(TraceHeaders.MDC_KEY, "trace-compare-77");
            Future<String> seen = executor.submit(() -> MDC.get(TraceHeaders.MDC_KEY));
            MDC.clear();

            assertThat(seen.get()).isEqualTo("trace-compare-77");

            Future<String> cleanNext = executor.submit(() -> MDC.get(TraceHeaders.MDC_KEY));
            assertThat(cleanNext.get()).isNull();
        } finally {
            MDC.clear();
        }
    }
}
