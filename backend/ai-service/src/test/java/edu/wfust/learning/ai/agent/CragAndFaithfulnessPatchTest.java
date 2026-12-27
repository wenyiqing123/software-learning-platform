package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CragAndFaithfulnessPatchTest {

    @Test
    void cragGateRewritesOnceOnIncorrectAndPreservesV19EmptyEvidenceOnFallback() {
        AgentScopeProperties.Faithfulness cfg = new AgentScopeProperties.Faithfulness();
        PythonKnowledgeResponse offTopic = new PythonKnowledgeResponse(
                "白盒测试怎么覆盖分支？",
                List.of(new PythonEntity("TCP", "TCP", "GRAPH", 0.4)),
                List.of(new PythonTriple("TCP协议", "属于", "传输层", 0.3)),
                "p", true, "t");
        PythonKnowledgeResponse better = new PythonKnowledgeResponse(
                "白盒测试",
                List.of(new PythonEntity("白盒测试", "白盒测试", "GRAPH", 0.95)),
                List.of(new PythonTriple("白盒测试", "涵盖", "分支覆盖与条件覆盖", 0.92)),
                "p", true, "t");

        AtomicInteger retries = new AtomicInteger(0);
        CragRetrievalGateSupport.GatedOutcome rewritten = CragRetrievalGateSupport.apply(
                "请问白盒测试如何覆盖分支条件？",
                List.of("白盒测试"),
                offTopic,
                cfg,
                q -> {
                    retries.incrementAndGet();
                    assertThat(q).isEqualTo("白盒测试");
                    return better;
                });

        assertThat(retries.get()).isEqualTo(1);
        assertThat(rewritten.action()).isEqualTo(CragRetrievalGateSupport.ACTION_INCORRECT_REWRITTEN);
        assertThat(rewritten.response().hasEvidence()).isTrue();
        assertThat(rewritten.response().triples()).hasSize(1);
        assertThat(rewritten.response().triples().getFirst().subject()).isEqualTo("白盒测试");

        // 重检仍为空 -> 诚实返回 hasEvidence=false 保全 V19 在线 0 三元组转交教师红线
        CragRetrievalGateSupport.GatedOutcome fallback = CragRetrievalGateSupport.apply(
                "请问白盒测试如何覆盖分支条件？",
                List.of("白盒测试"),
                offTopic,
                cfg,
                q -> new PythonKnowledgeResponse(q, List.of(), List.of(), "", false, ""));

        assertThat(fallback.action()).isEqualTo(CragRetrievalGateSupport.ACTION_INCORRECT_FALLBACK);
        assertThat(fallback.response().hasEvidence()).isFalse();
        assertThat(fallback.response().triples()).isEmpty();
    }

    @Test
    void cragGatePropagatesKnowledgeServiceUnavailableWithoutSwallowing503() {
        AgentScopeProperties.Faithfulness cfg = new AgentScopeProperties.Faithfulness();
        PythonKnowledgeResponse offTopic = new PythonKnowledgeResponse(
                "白盒测试怎么覆盖分支？",
                List.of(),
                List.of(new PythonTriple("IP地址", "用于", "寻址", 0.2)),
                "", true, "");

        assertThatThrownBy(() -> CragRetrievalGateSupport.apply(
                "请问白盒测试怎么覆盖分支？",
                List.of("白盒测试"),
                offTopic,
                cfg,
                q -> { throw new KnowledgeServiceUnavailableException("Bridge 503", null); }))
                .isInstanceOf(KnowledgeServiceUnavailableException.class);
    }

    @Test
    void observabilityTracksCragPatchAndScaffoldTransitionWithLegacySnapshotCompat() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        String legacyJson = """
                {
                  "totalRuns": 8,
                  "successRuns": 7,
                  "failedRuns": 1,
                  "degradedRuns": 0,
                  "durationSumMs": 1600,
                  "totalEstimatedTokens": 2400,
                  "socraticRuns": 2,
                  "faithfulnessAuditedRuns": 4
                }
                """;
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(legacyJson);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());
        store.recordCragAction(CragRetrievalGateSupport.ACTION_CORRECT);
        store.recordCragAction(CragRetrievalGateSupport.ACTION_AMBIGUOUS);
        store.recordCragAction(CragRetrievalGateSupport.ACTION_INCORRECT_REWRITTEN);
        store.recordCragAction(CragRetrievalGateSupport.ACTION_INCORRECT_FALLBACK);
        store.recordFaithfulnessPatch(true);
        store.recordFaithfulnessPatch(false);
        store.recordTutorRun(
                "trace-crag-1", "101", "sess-1", "TUTOR_STREAM", "agentscope-v3", false,
                320L, 480L, "SUCCESS", List.of(), List.of(), null, null,
                "run-1", "COMPLETED", "PLANNING->MONITORING");

        OverviewResponse overview = store.getOverview(10);
        assertThat(overview.summary().totalRuns()).isEqualTo(9L);
        assertThat(overview.faithfulness().cragCorrectCount()).isEqualTo(1L);
        assertThat(overview.faithfulness().cragAmbiguousCount()).isEqualTo(1L);
        assertThat(overview.faithfulness().cragIncorrectRewrittenCount()).isEqualTo(1L);
        assertThat(overview.faithfulness().cragIncorrectFallbackCount()).isEqualTo(1L);
        assertThat(overview.faithfulness().patchTriggeredCount()).isEqualTo(2L);
        assertThat(overview.faithfulness().patchEmittedCount()).isEqualTo(1L);
        assertThat(overview.recentTraces().getFirst().scaffoldTransition()).isEqualTo("PLANNING->MONITORING");
    }
}
