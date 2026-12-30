package edu.wfust.learning.platform.search;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ElasticsearchRestClientTest {
    private HttpServer server;
    private final ObjectMapper json = new ObjectMapper();

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    @Test
    void supportsEnsureIndexBulkUpsertCountAndScopedSearchWithBasicAuth() throws IOException {
        AtomicReference<String> capturedAuth = new AtomicReference<>("");
        AtomicReference<String> capturedIndexBody = new AtomicReference<>("");
        AtomicReference<String> capturedSearchBody = new AtomicReference<>("");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();

        server.createContext("/_cluster/health", ex -> {
            capturedAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            respondJson(ex, 200, "{\"cluster_name\":\"test-cluster\",\"status\":\"green\"}");
        });
        server.createContext("/", ex -> respondJson(ex, 200, "{\"cluster_name\":\"test-cluster\",\"version\":{\"number\":\"9.5.4\"}}"));
        server.createContext("/slp_longtext_v1", ex -> {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            if ("HEAD".equals(method)) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
            } else if ("PUT".equals(method) && "/slp_longtext_v1".equals(path)) {
                capturedIndexBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                respondJson(ex, 200, "{\"acknowledged\":true}");
            } else if (path.endsWith("/_count")) {
                respondJson(ex, 200, "{\"count\":2}");
            } else if (path.endsWith("/_search")) {
                capturedSearchBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String hitsJson = """
                        {
                          "hits": {
                            "total": { "value": 1 },
                            "hits": [
                              {
                                "_id": "NOTE:7",
                                "_score": 4.2,
                                "_source": {
                                  "docId": "NOTE:7",
                                  "docType": "NOTE",
                                  "sourceId": 7,
                                  "title": "等价类笔记",
                                  "body": "复习等价类划分与边界值",
                                  "sectionId": 12
                                },
                                "highlight": {
                                  "body": ["复习[[SLP_HL]]等价类[[/SLP_HL]]划分与边界值"]
                                }
                              }
                            ]
                          }
                        }
                        """;
                respondJson(ex, 200, hitsJson);
            } else {
                ex.sendResponseHeaders(404, -1);
                ex.close();
            }
        });
        server.createContext("/_bulk", ex -> respondJson(ex, 200, "{\"errors\":false,\"items\":[{},{}]}"));
        server.start();

        var props = new ElasticsearchProperties();
        props.setEnabled(true);
        props.setUris("http://127.0.0.1:" + port);
        props.setUsername("elastic");
        props.setPassword("secret-pass");
        var client = new ElasticsearchRestClient(props, json);

        assertThat(client.isHealthy()).isTrue();
        assertThat(capturedAuth.get()).startsWith("Basic ");
        assertThat(client.fetchClusterInfo()).isEqualTo(new SearchModels.ClusterInfo("test-cluster", "9.5.4"));

        client.ensureIndex();
        assertThat(capturedIndexBody.get()).contains("slp_cn_analyzer", "cjk_bigram");

        int bulkCount = client.bulkUpsert(List.of(
                new SearchModels.LongTextDocument("NOTE:7", SearchModels.DocType.NOTE, 7L, "PRIVATE", 99L, "等价类笔记", "复习等价类划分", "测试", null, 12L, 3L, null, "2026-12-30T10:00:00")
        ));
        assertThat(bulkCount).isEqualTo(1);
        assertThat(client.countDocuments()).isEqualTo(2L);

        var resp = client.search(99L, false, "等价类", SearchModels.DocType.NOTE, 8);
        assertThat(resp.engine()).isEqualTo(SearchModels.ENGINE_ELASTICSEARCH);
        assertThat(resp.total()).isEqualTo(1L);
        assertThat(resp.hits()).hasSize(1);
        assertThat(resp.hits().getFirst().segments()).anyMatch(s -> s.matched() && s.text().equals("等价类"));
        assertThat(capturedSearchBody.get()).contains("\"ownerUserId\":99").contains("\"visibility\":\"PUBLIC\"");
    }

    @Test
    void rejectsUnsafeIndexNames() {
        var props = new ElasticsearchProperties();
        props.setEnabled(true);
        props.setIndexName("../_all");
        var client = new ElasticsearchRestClient(props, json);
        assertThatThrownBy(client::indexName).isInstanceOf(IllegalArgumentException.class);
    }

    private static void respondJson(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
