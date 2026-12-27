package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ExtractedTripleDraft;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.GraphSnapshotPayload;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.ParsedPptxResponse;
import edu.wfust.learning.ai.agent.pipeline.PptPipelineModels.SlidePayload;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.common.TraceHeaders;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PptCrossGraphAuditTest {

    @Test
    void crossGraphAuditUnselectsPrereqCycleAndAsymmetricConflictWhileKeepingCanonicalSuggestionSelected() {
        AgentScopeProperties props = new AgentScopeProperties();
        assertThat(props.getPptPipeline().isCrossGraphAuditEnabled()).isTrue();

        PptPipelineBridgeClient bridgeClient = mock(PptPipelineBridgeClient.class);
        when(bridgeClient.fetchSpace3GraphSnapshot("tr-cross-1")).thenReturn(
                new GraphSnapshotPayload(
                        3,
                        4,
                        2,
                        List.of("黑盒测试", "等价类划分", "边界值分析", "SpringBoot"),
                        List.of(
                                List.of("黑盒测试", "前置于", "等价类划分"),
                                List.of("等价类划分", "前置于", "边界值分析")
                        )
                )
        );

        Iter2TripleExtractionService.AgentTextInvoker stubInvoker = (name, sys, user, timeout) -> """
                {"triples":[
                  {"subject":"边界值分析","predicate":"前置于","object":"黑盒测试","confidence":0.91,"slideNumbers":[1],"evidenceQuote":"边界值分析与黑盒测试"},
                  {"subject":"等价类划分","predicate":"前置于","object":"黑盒测试","confidence":0.89,"slideNumbers":[1],"evidenceQuote":"等价类划分与黑盒测试"},
                  {"subject":"SpringBoot框架","predicate":"包含","object":"自动装配","confidence":0.94,"slideNumbers":[2],"evidenceQuote":"SpringBoot框架包含自动装配"}
                ]}
                """;

        Iter2TripleExtractionService extractor = new Iter2TripleExtractionService(
                props, bridgeClient, JsonMapper.builder().build(), stubInvoker);

        ParsedPptxResponse parsed = new ParsedPptxResponse(
                "ch3.pptx",
                2,
                2,
                false,
                List.of(
                        new SlidePayload(1, "黑盒方法", "边界值分析与黑盒测试以及等价类划分与黑盒测试。", "", 24),
                        new SlidePayload(2, "自动装配", "SpringBoot框架包含自动装配。", "", 15)
                )
        );

        var result = extractor.extract(parsed, "软件测试", "tr-cross-1");
        assertThat(result.triples()).hasSize(3);

        ExtractedTripleDraft threeHopCycle = result.triples().get(0);
        assertThat(threeHopCycle.subject()).isEqualTo("边界值分析");
        assertThat(threeHopCycle.guardFlags()).contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_PREREQ_CYCLE);
        assertThat(threeHopCycle.conflictDetail()).contains("边界值分析 → 黑盒测试 → 等价类划分 → 边界值分析");
        assertThat(threeHopCycle.selected()).isFalse();

        ExtractedTripleDraft asymmetricConflict = result.triples().get(1);
        assertThat(asymmetricConflict.subject()).isEqualTo("等价类划分");
        assertThat(asymmetricConflict.guardFlags())
                .contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_ASYMMETRIC_CONFLICT);
        assertThat(asymmetricConflict.conflictDetail()).isNotBlank();
        assertThat(asymmetricConflict.selected()).isFalse();

        ExtractedTripleDraft canonicalSuggestionOnly = result.triples().get(2);
        assertThat(canonicalSuggestionOnly.subject()).isEqualTo("SpringBoot框架");
        assertThat(canonicalSuggestionOnly.guardFlags())
                .contains(CrossGraphTopologyAuditor.FLAG_ENTITY_CANONICAL_SUGGESTION);
        assertThat(canonicalSuggestionOnly.canonicalSubjectSuggestion()).isEqualTo("SpringBoot");
        assertThat(canonicalSuggestionOnly.canonicalObjectSuggestion()).isNull();
        assertThat(canonicalSuggestionOnly.conflictDetail()).isNull();
        assertThat(canonicalSuggestionOnly.selected()).isTrue();
    }

    @Test
    void bridgeClientFetchSpace3GraphSnapshotSendsInternalTokenAndDegradesGracefullyOnOfflineOrMissingToken() {
        RestClient.Builder bridgeBuilder = RestClient.builder().baseUrl("http://bridge.local");
        MockRestServiceServer server = MockRestServiceServer.bindTo(bridgeBuilder).build();
        RestClient learningClient = RestClient.builder().baseUrl("http://learning.local").build();
        PythonKnowledgeClient knowledgeClient = mock(PythonKnowledgeClient.class);

        PptPipelineBridgeClient client = new PptPipelineBridgeClient(
                bridgeBuilder.build(),
                learningClient,
                knowledgeClient,
                JsonMapper.builder().build(),
                "bridge-secret-token"
        );

        server.expect(requestTo("http://bridge.local/internal/knowledge/graph-snapshot?spaceId=3"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(PptPipelineBridgeClient.INTERNAL_TOKEN_HEADER, "bridge-secret-token"))
                .andExpect(header(TraceHeaders.REQUEST_ID, "tr-snap-1"))
                .andRespond(withSuccess("""
                        {"spaceId":3,"entityCount":2,"tripleCount":1,"entities":["黑盒测试","等价类划分"],"triples":[["黑盒测试","包含","等价类划分"]]}
                        """, MediaType.APPLICATION_JSON));

        GraphSnapshotPayload snapshot = client.fetchSpace3GraphSnapshot("tr-snap-1");
        assertThat(snapshot.spaceId()).isEqualTo(3);
        assertThat(snapshot.entities()).containsExactly("黑盒测试", "等价类划分");
        assertThat(snapshot.triples()).hasSize(1);
        server.verify();

        // Bridge 503 时静默降级返回空快照，不阻断 iter2 抽取
        server.reset();
        server.expect(requestTo("http://bridge.local/internal/knowledge/graph-snapshot?spaceId=3"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        GraphSnapshotPayload degraded = client.fetchSpace3GraphSnapshot("tr-snap-2");
        assertThat(degraded.triples()).isEmpty();
        assertThat(degraded.entities()).isEmpty();

        // 未配置 internalToken 时直接返回空快照，不发无效请求
        PptPipelineBridgeClient tokenless = new PptPipelineBridgeClient(
                bridgeBuilder.build(), learningClient, knowledgeClient, JsonMapper.builder().build(), "");
        GraphSnapshotPayload empty = tokenless.fetchSpace3GraphSnapshot("tr-snap-3");
        assertThat(empty.triples()).isEmpty();
    }
}
