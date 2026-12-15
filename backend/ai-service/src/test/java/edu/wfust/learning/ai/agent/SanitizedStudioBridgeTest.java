package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentObservabilityModels.RecentTraceItem;
import io.agentscope.core.message.Msg;
import io.agentscope.core.studio.StudioClient;
import io.agentscope.core.studio.StudioConfig;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SanitizedStudioBridgeTest {

    @Test
    void disabledByDefaultDoesNotInitializeTransportOrSendAnything() {
        AgentScopeProperties props = new AgentScopeProperties();
        assertThat(props.getStudio().isEnabled()).isFalse();

        AtomicInteger calls = new AtomicInteger(0);
        SanitizedStudioBridge.StudioTransport transport = new SanitizedStudioBridge.StudioTransport() {
            @Override
            public void registerRun(StudioConfig config, Duration timeout) {
                calls.incrementAndGet();
            }

            @Override
            public void pushMessage(Msg msg, Duration timeout) {
                calls.incrementAndGet();
            }

            @Override
            public void shutdown() {
            }
        };

        SanitizedStudioBridge bridge = new SanitizedStudioBridge(props, transport, Clock.systemUTC());
        try {
            boolean accepted = bridge.publishAsync(sampleTrace("trace-off"));
            assertThat(accepted).isFalse();
            assertThat(bridge.healthSnapshot().status()).isEqualTo("DISABLED");
            assertThat(calls.get()).isZero();
        } finally {
            bridge.destroy();
        }
    }

    @Test
    void explicitlyResolvesFullTracingUrlAndSupportsRealStudioClientWithoutExcludedDeps() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getStudio().setEnabled(true);
        props.getStudio().setUrl("http://127.0.0.1:3000/");
        props.getStudio().setTracingUrl("");

        assertThat(props.getStudio().resolvedTracingUrl()).isEqualTo("http://127.0.0.1:3000/v1/traces");

        SanitizedStudioBridge bridge = new SanitizedStudioBridge(props, new SanitizedStudioBridge.StudioTransport() {
            @Override
            public void registerRun(StudioConfig config, Duration timeout) {
            }

            @Override
            public void pushMessage(Msg msg, Duration timeout) {
            }

            @Override
            public void shutdown() {
            }
        }, Clock.systemUTC());
        try {
            StudioConfig cfg = bridge.buildStudioConfig();
            assertThat(cfg.getTracingUrl()).isEqualTo("http://127.0.0.1:3000/v1/traces");
            assertThat(cfg.getMaxRetries()).isZero();

            // 确认在剔除 socket.io-client 与 opentelemetry 传递依赖后仍可安全实例化真实 StudioClient
            StudioClient client = new StudioClient(cfg);
            client.shutdown();
        } finally {
            bridge.destroy();
        }
    }

    @Test
    void degradesSilentlyWhenStudioUnreachableAndDropsOverflowWithoutBlocking() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getStudio().setEnabled(true);
        props.getStudio().setUrl("http://127.0.0.1:39999");
        props.getStudio().setQueueCapacity(16);

        CountDownLatch attempted = new CountDownLatch(1);
        SanitizedStudioBridge.StudioTransport failingTransport = new SanitizedStudioBridge.StudioTransport() {
            @Override
            public void registerRun(StudioConfig config, Duration timeout) throws Exception {
                attempted.countDown();
                throw new IOException("Connection refused Bearer secret-jwt sk-1234567890abcdef");
            }

            @Override
            public void pushMessage(Msg msg, Duration timeout) {
            }

            @Override
            public void shutdown() {
            }
        };

        SanitizedStudioBridge bridge = new SanitizedStudioBridge(
                props, failingTransport, Clock.fixed(Instant.parse("2026-12-15T06:00:00Z"), ZoneOffset.UTC));
        try {
            bridge.publishAsync(sampleTrace("trace-down"));
            assertThat(attempted.await(3, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(150);

            SanitizedStudioBridge.StudioHealthSnapshot snap = bridge.healthSnapshot();
            assertThat(snap.status()).isEqualTo("DEGRADED");
            assertThat(snap.lastErrorSummary()).doesNotContain("secret-jwt").doesNotContain("sk-1234567890abcdef");

            // 模拟阻塞队列满时不阻塞主线程且计入丢弃数
            CountDownLatch holdWorker = new CountDownLatch(1);
            SanitizedStudioBridge.StudioTransport slowTransport = new SanitizedStudioBridge.StudioTransport() {
                @Override
                public void registerRun(StudioConfig config, Duration timeout) throws Exception {
                    holdWorker.await(3, TimeUnit.SECONDS);
                }

                @Override
                public void pushMessage(Msg msg, Duration timeout) {
                }

                @Override
                public void shutdown() {
                }
            };
            SanitizedStudioBridge overflowBridge = new SanitizedStudioBridge(props, slowTransport, Clock.systemUTC());
            try {
                for (int i = 0; i < 40; i++) {
                    overflowBridge.publishAsync(sampleTrace("trace-q-" + i));
                }
                assertThat(overflowBridge.healthSnapshot().droppedReports()).isGreaterThan(0L);
            } finally {
                holdWorker.countDown();
                overflowBridge.destroy();
            }
        } finally {
            bridge.destroy();
        }
    }

    @Test
    void pushedMessageIsStrictlySanitizedAndNeverLeaksPromptsOrSecrets() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getStudio().setEnabled(true);
        props.getStudio().setUrl("http://127.0.0.1:3000");

        CopyOnWriteArrayList<Msg> pushed = new CopyOnWriteArrayList<>();
        CountDownLatch delivered = new CountDownLatch(1);
        SanitizedStudioBridge.StudioTransport okTransport = new SanitizedStudioBridge.StudioTransport() {
            @Override
            public void registerRun(StudioConfig config, Duration timeout) {
            }

            @Override
            public void pushMessage(Msg msg, Duration timeout) {
                pushed.add(msg);
                delivered.countDown();
            }

            @Override
            public void shutdown() {
            }
        };

        SanitizedStudioBridge bridge = new SanitizedStudioBridge(props, okTransport, Clock.systemUTC());
        try {
            RecentTraceItem dirty = new RecentTraceItem(
                    "trace-clean-1",
                    "STU-ABCDEF",
                    "TUTOR_STREAM[GROUNDED_ANSWER_V3]",
                    "agentscope-v3",
                    true,
                    List.of("LearnerContextAnalyst"),
                    2,
                    188L,
                    512L,
                    "SUCCESS",
                    "CREATE_LEARNING_NOTE",
                    "APPROVED",
                    "2026-12-15T06:00:00Z"
            );
            bridge.publishAsync(dirty);
            assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(pushed).hasSize(1);
            String body = pushed.getFirst().getTextContent();
            assertThat(body).contains("traceId=trace-clean-1", "session=STU-ABCDEF", "hitl=CREATE_LEARNING_NOTE/APPROVED");
            assertThat(body).doesNotContain("[GROUNDED_ANSWER_V3]", "[EVIDENCE_SELECTION_V1]", "系统提示词", "answer_json");
        } finally {
            bridge.destroy();
        }
    }

    private static RecentTraceItem sampleTrace(String traceId) {
        return new RecentTraceItem(
                traceId, "STU-123456", "TUTOR_ASK", "agentscope-v3",
                false, List.of("GraphEvidenceCoach"), 1, 95L, 200L,
                "SUCCESS", null, null, "2026-12-15T06:00:00Z");
    }
}
