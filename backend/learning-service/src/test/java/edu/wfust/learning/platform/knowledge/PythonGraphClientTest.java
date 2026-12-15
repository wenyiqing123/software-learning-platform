package edu.wfust.learning.platform.knowledge;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.ObjectMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

class PythonGraphClientTest {
    @Test void sendsOnlyExistingReadContractAndClampsTopK() throws Exception {
        var request = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/knowledge/retrieve", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"question\":\"UML\",\"entities\":[],\"triples\":[{\"subject\":\"UML\",\"predicate\":\"包含\",\"object\":\"类图\",\"score\":0.9}],\"prompt\":\"原始提示\",\"hasEvidence\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        server.start();
        try {
            var response = new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort()).retrieve("UML", 500);
            var payload = new ObjectMapper().readTree(request.get());
            assertThat(payload.path("spaceId").asInt()).isEqualTo(1);
            assertThat(payload.path("topK").asInt()).isEqualTo(200);
            assertThat(payload.path("entities").get(0).asText()).isEqualTo("UML");
            assertThat(response.triples()).hasSize(1);
        } finally { server.stop(0); }
    }

    @Test void rejectsEmptyDependencyResponseAsRestClientFailure() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/knowledge/retrieve", exchange -> { exchange.sendResponseHeaders(204, -1); exchange.close(); });
        server.start();
        try {
            var client = new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort());
            assertThatThrownBy(() -> client.retrieve("UML", 20)).isInstanceOf(RestClientException.class);
        } finally { server.stop(0); }
    }

    @Test void rejectsInvalidTimeoutConfigurationBeforeCreatingAClient() {
        assertThatThrownBy(() -> new PythonGraphClient("http://127.0.0.1:8999", Duration.ZERO, Duration.ofSeconds(2)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void forwardsConfiguredSpaceIdWhenSpecified() throws Exception {
        var request = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/knowledge/retrieve", exchange -> {
            request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = "{\"question\":\"订票\",\"entities\":[],\"triples\":[],\"prompt\":\"\",\"hasEvidence\":false}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        server.start();
        try {
            new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(1), Duration.ofSeconds(2), 2)
                    .retrieve("订票", 20);
            var payload = new ObjectMapper().readTree(request.get());
            assertThat(payload.path("spaceId").asInt()).isEqualTo(2);
        } finally { server.stop(0); }
    }

    @Test void deserializesOptionalTripleProvenanceWithoutBreakingLegacyPayloads() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/knowledge/retrieve", exchange -> {
            byte[] body = ("{\"question\":\"问题定义\",\"entities\":[],\"triples\":["
                    + "{\"subject\":\"问题定义\",\"predicate\":\"输出\",\"object\":\"问题定义报告\",\"score\":0.94,"
                    + "\"provenance\":{\"sourceDocument\":\"CH3项目可行性研究.pptx\",\"section\":\"可行性研究任务\","
                    + "\"slideNumbers\":[6],\"evidenceQuote\":\"最后输出是“问题定义报告”。\","
                    + "\"qualifiers\":[{\"kind\":\"scope\",\"text\":\"拟研发的新软件\"}]}}"
                    + "],\"prompt\":\"原始提示\",\"hasEvidence\":true}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var response = new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort(),
                    Duration.ofSeconds(1), Duration.ofSeconds(2), 2).retrieve("问题定义", 20);
            assertThat(response.triples()).singleElement().satisfies(triple -> {
                assertThat(triple.provenance()).isNotNull();
                assertThat(triple.provenance().sourceDocument()).isEqualTo("CH3项目可行性研究.pptx");
                assertThat(triple.provenance().section()).isEqualTo("可行性研究任务");
                assertThat(triple.provenance().slideNumbers()).containsExactly(6);
                assertThat(triple.provenance().evidenceQuote()).contains("问题定义报告");
                assertThat(triple.provenance().qualifiers()).singleElement()
                        .satisfies(q -> assertThat(q.kind()).isEqualTo("scope"));
            });
        } finally { server.stop(0); }
    }

    @Test void deserializesChineseSubjectMetadataInProvenanceForSpace3() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/knowledge/retrieve", exchange -> {
            byte[] body = ("{\"question\":\"黑盒测试\",\"entities\":[],\"triples\":["
                    + "{\"subject\":\"黑盒测试\",\"predicate\":\"别名\",\"object\":\"功能测试\",\"score\":0.95,"
                    + "\"provenance\":{\"sourceDocument\":\"01_软件测试.pptx\",\"section\":\"测试方法\","
                    + "\"slideNumbers\":[12],\"evidenceQuote\":\"黑盒测试又称为功能测试。\","
                    + "\"subjectId\":\"01_software_testing\",\"subjectName\":\"软件测试\"}}"
                    + "],\"prompt\":\"原始提示\",\"hasEvidence\":true}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var client = new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort(),
                    Duration.ofSeconds(1), Duration.ofSeconds(2), 3);
            assertThat(client.spaceId()).isEqualTo(3);
            var response = client.retrieve("黑盒测试", 20);
            assertThat(response.triples()).singleElement().satisfies(triple -> {
                assertThat(triple.provenance()).isNotNull();
                assertThat(triple.provenance().subjectId()).isEqualTo("01_software_testing");
                assertThat(triple.provenance().subjectName()).isEqualTo("软件测试");
            });
        } finally { server.stop(0); }
    }

    @Test void upsertTriplesEnforcesSpace3AndPropagatesInternalTokenAndTraceId() throws Exception {
        var reqBody = new AtomicReference<String>();
        var tokenHeader = new AtomicReference<String>();
        var traceHeader = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/knowledge/triples/upsert", exchange -> {
            tokenHeader.set(exchange.getRequestHeaders().getFirst(PythonGraphClient.INTERNAL_TOKEN_HEADER));
            traceHeader.set(exchange.getRequestHeaders().getFirst(edu.wfust.learning.common.TraceHeaders.REQUEST_ID));
            reqBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = ("{\"spaceId\":3,\"insertedVertices\":2,\"insertedEdges\":1,\"skippedDuplicates\":0,"
                    + "\"failedItems\":[],\"affectedEntities\":[\"数据流图\",\"边界平衡\"]}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, "trace-upsert-client-1");
        try {
            var client = new PythonGraphClient("http://127.0.0.1:" + server.getAddress().getPort(),
                    Duration.ofSeconds(1), Duration.ofSeconds(2), 3, "internal-secret-xyz");
            assertThatThrownBy(() -> client.upsertTriples(2, "软件工程",
                    java.util.List.of(new PythonGraphClient.TripleUpsertItem("A", "依赖", "B", null, null, java.util.List.of(), null, null))))
                    .isInstanceOf(IllegalArgumentException.class);

            var res = client.upsertTriples(3, "软件工程", java.util.List.of(
                    new PythonGraphClient.TripleUpsertItem("数据流图", "要求", "边界平衡", "ch3.pptx", "数据流建模", java.util.List.of(8), "父子图边界平衡", "软件工程")));
            assertThat(tokenHeader.get()).isEqualTo("internal-secret-xyz");
            assertThat(traceHeader.get()).isEqualTo("trace-upsert-client-1");
            var payload = new ObjectMapper().readTree(reqBody.get());
            assertThat(payload.path("spaceId").asInt()).isEqualTo(3);
            assertThat(payload.path("triples").get(0).path("subject").asText()).isEqualTo("数据流图");
            assertThat(res.insertedVertices()).isEqualTo(2);
            assertThat(res.insertedEdges()).isEqualTo(1);
            assertThat(res.affectedEntities()).containsExactly("数据流图", "边界平衡");
        } finally {
            org.slf4j.MDC.remove(edu.wfust.learning.common.TraceHeaders.MDC_KEY);
            server.stop(0);
        }
    }

    @Test void upsertTriplesRequiresInternalTokenAndWraps503() throws Exception {
        var noTokenClient = new PythonGraphClient("http://127.0.0.1:18999", Duration.ofSeconds(1), Duration.ofSeconds(1), 3, "");
        assertThatThrownBy(() -> noTokenClient.upsertTriples(3, "软件工程",
                java.util.List.of(new PythonGraphClient.TripleUpsertItem("A", "依赖", "B", null, null, java.util.List.of(), null, null))))
                .isInstanceOf(PythonGraphClient.KnowledgeGraphUnavailableException.class);
    }
}
