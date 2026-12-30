package edu.wfust.learning.platform.search;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

/**
 * 基于 Spring 原生 RestClient 的轻量级 Elasticsearch 8.x / 9.x REST 客户端。
 * 支持 HTTP、HTTPS 自定义 CA 证书（适配本机 ES 9.5.4 http_ca.crt）、Basic Auth 与 ApiKey，零重型第三方依赖。
 */
@Component
public class ElasticsearchRestClient {
    private static final Logger log = LoggerFactory.getLogger(ElasticsearchRestClient.class);
    private static final Pattern SAFE_INDEX_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,127}$");

    private final ElasticsearchProperties properties;
    private final ObjectMapper json;
    private final ElasticsearchCircuitBreaker circuitBreaker;
    private final ReentrantLock clientLock = new ReentrantLock();
    private volatile RestClient cachedClient;

    @Autowired
    public ElasticsearchRestClient(ElasticsearchProperties properties, ObjectMapper json) {
        this(properties, json, new ElasticsearchCircuitBreaker(
                properties == null ? 3 : properties.getCircuitFailureThreshold(),
                Duration.ofSeconds(properties == null ? 30 : Math.max(1, properties.getCircuitOpenSeconds()))
        ));
    }

    ElasticsearchRestClient(ElasticsearchProperties properties, ObjectMapper json, ElasticsearchCircuitBreaker circuitBreaker) {
        this.properties = properties;
        this.json = json;
        this.circuitBreaker = circuitBreaker == null
                ? new ElasticsearchCircuitBreaker(3, Duration.ofSeconds(30))
                : circuitBreaker;
    }

    public boolean isEnabled() {
        return properties != null && properties.isEnabled();
    }

    public String circuitState() {
        return circuitBreaker.stateName();
    }

    public boolean isCircuitOpen() {
        return circuitBreaker.state() == ElasticsearchCircuitBreaker.State.OPEN;
    }

    public String indexName() {
        String idx = properties.getIndexName() == null ? "slp_longtext_v1" : properties.getIndexName().trim();
        if (!SAFE_INDEX_PATTERN.matcher(idx).matches()) {
            throw new IllegalArgumentException("非法的 Elasticsearch 索引名称: " + idx);
        }
        return idx;
    }

    public boolean isHealthy() {
        if (!isEnabled()) return false;
        try {
            return Boolean.TRUE.equals(client().get()
                    .uri("/_cluster/health")
                    .exchange((req, resp) -> resp.getStatusCode().is2xxSuccessful()));
        } catch (RuntimeException ex) {
            log.debug("Elasticsearch health probe failed: {}", ex.getMessage());
            return false;
        }
    }

    public SearchModels.ClusterInfo fetchClusterInfo() {
        String body = client().get().uri("/").retrieve().body(String.class);
        if (body == null || body.isBlank()) return new SearchModels.ClusterInfo("unknown", "unknown");
        JsonNode root = json.readTree(body);
        String name = root.path("cluster_name").asString("unknown");
        String version = root.path("version").path("number").asString("unknown");
        return new SearchModels.ClusterInfo(name, version);
    }

    public void ensureIndex() {
        String idx = indexName();
        Boolean exists = client().head()
                .uri("/" + idx)
                .exchange((req, resp) -> resp.getStatusCode().is2xxSuccessful());
        if (Boolean.TRUE.equals(exists)) return;

        String analyzer = effectiveAnalyzer();
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("number_of_shards", 1);
        settings.put("number_of_replicas", 0);
        if ("slp_cn_analyzer".equals(analyzer)) {
            settings.put("analysis", Map.of(
                    "analyzer", Map.of(
                            "slp_cn_analyzer", Map.of(
                                    "type", "custom",
                                    "tokenizer", "standard",
                                    "filter", List.of("lowercase", "cjk_width", "cjk_bigram")
                            )
                    )
            ));
        }
        body.put("settings", settings);

        Map<String, Object> props = new LinkedHashMap<>();
        props.put("docId", Map.of("type", "keyword"));
        props.put("docType", Map.of("type", "keyword"));
        props.put("sourceId", Map.of("type", "long"));
        props.put("visibility", Map.of("type", "keyword"));
        props.put("ownerUserId", Map.of("type", "long"));
        props.put("title", Map.of("type", "text", "analyzer", analyzer, "search_analyzer", analyzer));
        props.put("body", Map.of("type", "text", "analyzer", analyzer, "search_analyzer", analyzer));
        props.put("tags", Map.of("type", "text", "analyzer", analyzer, "search_analyzer", analyzer));
        props.put("courseId", Map.of("type", "long"));
        props.put("sectionId", Map.of("type", "long"));
        props.put("knowledgePointId", Map.of("type", "long"));
        props.put("sessionId", Map.of("type", "long"));
        props.put("updatedAt", Map.of("type", "keyword"));
        body.put("mappings", Map.of("properties", props));

        try {
            client().put()
                    .uri("/" + idx)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Created Elasticsearch index {} with analyzer {}", idx, analyzer);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 400 && ex.getResponseBodyAsString().contains("resource_already_exists_exception")) {
                return;
            }
            throw ex;
        }
    }

    public void upsert(SearchModels.LongTextDocument doc) {
        if (doc == null) return;
        ensureCircuitAllows();
        try {
            String encodedId = encodePathSegment(doc.docId());
            client().put()
                    .uri("/" + indexName() + "/_doc/" + encodedId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(toSourceMap(doc)))
                    .retrieve()
                    .toBodilessEntity();
            circuitBreaker.recordSuccess();
        } catch (RuntimeException ex) {
            recordCircuitFailureIfTransient(ex);
            throw ex;
        }
    }

    public void deleteById(String docId) {
        if (docId == null || docId.isBlank()) return;
        ensureCircuitAllows();
        try {
            client().delete()
                    .uri("/" + indexName() + "/_doc/" + encodePathSegment(docId))
                    .exchange((req, resp) -> null);
            circuitBreaker.recordSuccess();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) {
                circuitBreaker.recordSuccess();
                return;
            }
            recordCircuitFailureIfTransient(ex);
            throw ex;
        } catch (RuntimeException ex) {
            recordCircuitFailureIfTransient(ex);
            throw ex;
        }
    }

    public void deleteMessagesBySession(long sessionId) {
        Map<String, Object> query = Map.of(
                "query", Map.of(
                        "bool", Map.of(
                                "filter", List.of(
                                        Map.of("term", Map.of("docType", SearchModels.DocType.TUTOR_MESSAGE.name())),
                                        Map.of("term", Map.of("sessionId", sessionId))
                                )
                        )
                )
        );
        client().post()
                .uri("/" + indexName() + "/_delete_by_query?conflicts=proceed")
                .contentType(MediaType.APPLICATION_JSON)
                .body(json.writeValueAsString(query))
                .retrieve()
                .toBodilessEntity();
    }

    public int bulkUpsert(List<SearchModels.LongTextDocument> docs) {
        if (docs == null || docs.isEmpty()) return 0;
        ensureCircuitAllows();
        String idx = indexName();
        StringBuilder ndjson = new StringBuilder(docs.size() * 256);
        for (SearchModels.LongTextDocument doc : docs) {
            ndjson.append(json.writeValueAsString(Map.of("index", Map.of("_index", idx, "_id", doc.docId()))))
                    .append('\n')
                    .append(json.writeValueAsString(toSourceMap(doc)))
                    .append('\n');
        }
        try {
            String respBody = client().post()
                    .uri("/_bulk?refresh=wait_for")
                    .contentType(MediaType.parseMediaType("application/x-ndjson"))
                    .body(ndjson.toString())
                    .retrieve()
                    .body(String.class);
            if (respBody != null && !respBody.isBlank()) {
                JsonNode root = json.readTree(respBody);
                if (root.path("errors").asBoolean(false)) {
                    log.warn("Elasticsearch bulk upsert completed with partial errors for index {}", idx);
                }
            }
            circuitBreaker.recordSuccess();
            return docs.size();
        } catch (RuntimeException ex) {
            recordCircuitFailureIfTransient(ex);
            throw ex;
        }
    }

    public long countDocuments() {
        try {
            String body = client().get()
                    .uri("/" + indexName() + "/_count")
                    .retrieve()
                    .body(String.class);
            if (body == null || body.isBlank()) return 0L;
            return json.readTree(body).path("count").asLong(0L);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 404) return 0L;
            throw ex;
        }
    }

    public SearchModels.FullTextSearchResponse search(
            long userId,
            boolean isAdmin,
            String query,
            SearchModels.DocType typeFilter,
            int limit
    ) {
        ensureCircuitAllows();
        long startNs = System.nanoTime();
        List<Map<String, Object>> visibilityClauses = new ArrayList<>();
        visibilityClauses.add(Map.of("term", Map.of("visibility", SearchModels.VISIBILITY_PUBLIC)));
        visibilityClauses.add(Map.of("term", Map.of("ownerUserId", userId)));
        if (isAdmin) {
            visibilityClauses.add(Map.of("term", Map.of("docType", SearchModels.DocType.TEACHER_QA.name())));
        }

        List<Map<String, Object>> filters = new ArrayList<>();
        filters.add(Map.of("bool", Map.of("should", visibilityClauses, "minimum_should_match", 1)));
        if (typeFilter != null) {
            filters.add(Map.of("term", Map.of("docType", typeFilter.name())));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", Math.max(1, Math.min(30, limit)));
        body.put("query", Map.of(
                "bool", Map.of(
                        "must", List.of(Map.of(
                                "multi_match", Map.of(
                                        "query", query,
                                        "fields", List.of("title^3", "tags^2", "body"),
                                        "operator", "or"
                                )
                        )),
                        "filter", filters
                )
        ));
        body.put("highlight", Map.of(
                "pre_tags", List.of(HighlightSegmentParser.HL_START),
                "post_tags", List.of(HighlightSegmentParser.HL_END),
                "fragment_size", 110,
                "number_of_fragments", 1,
                "fields", Map.of(
                        "body", Map.of(),
                        "title", Map.of("number_of_fragments", 0)
                )
        ));

        String raw;
        try {
            raw = client().post()
                    .uri("/" + indexName() + "/_search")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
            circuitBreaker.recordSuccess();
        } catch (RuntimeException ex) {
            recordCircuitFailureIfTransient(ex);
            throw ex;
        }

        long tookMs = (System.nanoTime() - startNs) / 1_000_000L;
        if (raw == null || raw.isBlank()) {
            return new SearchModels.FullTextSearchResponse(query, SearchModels.ENGINE_ELASTICSEARCH, 0L, tookMs, List.of());
        }

        JsonNode root = json.readTree(raw);
        long total = root.path("hits").path("total").path("value").asLong(0L);
        List<SearchModels.FullTextHit> hits = new ArrayList<>();
        for (JsonNode hit : root.path("hits").path("hits")) {
            JsonNode src = hit.path("_source");
            String docTypeStr = src.path("docType").asString("COURSE_SECTION");
            SearchModels.DocType dt = SearchModels.DocType.parseOptional(docTypeStr);
            String title = src.path("title").asString("");
            String docBody = src.path("body").asString("");

            JsonNode hlBody = hit.path("highlight").path("body");
            JsonNode hlTitle = hit.path("highlight").path("title");
            String hlRaw = "";
            if (hlBody.isArray() && !hlBody.isEmpty()) {
                hlRaw = hlBody.get(0).asString("");
            } else if (hlTitle.isArray() && !hlTitle.isEmpty()) {
                hlRaw = hlTitle.get(0).asString("");
            }

            String snippet;
            List<SearchModels.HighlightSegment> segments;
            if (!hlRaw.isBlank()) {
                snippet = HighlightSegmentParser.stripSentinel(hlRaw);
                segments = HighlightSegmentParser.parseSentinel(hlRaw);
            } else {
                var fb = HighlightSegmentParser.buildFallbackSnippet(docBody.isBlank() ? title : docBody, query, 120);
                snippet = fb.snippet();
                segments = fb.segments();
            }

            hits.add(new SearchModels.FullTextHit(
                    src.path("docId").asString(hit.path("_id").asString("")),
                    dt == null ? docTypeStr : dt.name(),
                    dt == null ? docTypeStr : dt.label(),
                    src.path("sourceId").asLong(0L),
                    title,
                    snippet,
                    segments,
                    hit.path("_score").asDouble(0.0),
                    nullableLong(src, "courseId"),
                    nullableLong(src, "sectionId"),
                    nullableLong(src, "knowledgePointId"),
                    nullableLong(src, "sessionId"),
                    src.path("updatedAt").asString("")
            ));
        }
        return new SearchModels.FullTextSearchResponse(query, SearchModels.ENGINE_ELASTICSEARCH, total, tookMs, List.copyOf(hits));
    }

    private void ensureCircuitAllows() {
        if (!circuitBreaker.allowRequest()) {
            throw new IllegalStateException("Elasticsearch circuit OPEN");
        }
    }

    private void recordCircuitFailureIfTransient(RuntimeException ex) {
        if (ex instanceof RestClientResponseException httpEx && httpEx.getStatusCode().is4xxClientError()) {
            return;
        }
        circuitBreaker.recordFailure();
    }

    private RestClient client() {
        RestClient existing = cachedClient;
        if (existing != null) return existing;
        clientLock.lock();
        try {
            if (cachedClient != null) return cachedClient;
            cachedClient = buildClient();
            return cachedClient;
        } finally {
            clientLock.unlock();
        }
    }

    private RestClient buildClient() {
        String baseUrl = normalizeBaseUrl(properties.getUris());
        Duration connectTimeout = properties.getConnectTimeout() == null ? Duration.ofSeconds(2) : properties.getConnectTimeout();
        Duration readTimeout = properties.getReadTimeout() == null ? Duration.ofSeconds(5) : properties.getReadTimeout();

        HttpClient.Builder httpBuilder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout);

        String caPath = properties.getCaCertPath() == null ? "" : properties.getCaCertPath().trim();
        if (!caPath.isEmpty()) {
            httpBuilder.sslContext(buildSslContext(caPath));
        }

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpBuilder.build());
        factory.setReadTimeout(readTimeout);

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory);

        String apiKey = properties.getApiKey() == null ? "" : properties.getApiKey().trim();
        String username = properties.getUsername() == null ? "" : properties.getUsername().trim();
        String password = properties.getPassword() == null ? "" : properties.getPassword();
        if (!apiKey.isEmpty()) {
            builder.defaultHeader("Authorization", "ApiKey " + apiKey);
        } else if (!username.isEmpty()) {
            String rawCreds = username + ":" + password;
            String encoded = Base64.getEncoder().encodeToString(rawCreds.getBytes(StandardCharsets.UTF_8));
            builder.defaultHeader("Authorization", "Basic " + encoded);
        }
        return builder.build();
    }

    private static SSLContext buildSslContext(String caCertPath) {
        try {
            Path path = Path.of(caCertPath);
            if (!Files.isRegularFile(path)) {
                throw new IllegalStateException("Elasticsearch CA 证书文件不存在: " + caCertPath);
            }
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Certificate cert;
            try (InputStream in = Files.newInputStream(path)) {
                cert = cf.generateCertificate(in);
            }
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            ks.setCertificateEntry("es-ca", cert);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, tmf.getTrustManagers(), null);
            return sslContext;
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("无法加载 Elasticsearch CA 证书: " + ex.getMessage(), ex);
        }
    }

    private Map<String, Object> toSourceMap(SearchModels.LongTextDocument doc) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("docId", doc.docId());
        map.put("docType", doc.docType().name());
        map.put("sourceId", doc.sourceId());
        map.put("visibility", doc.visibility());
        if (doc.ownerUserId() != null) map.put("ownerUserId", doc.ownerUserId());
        map.put("title", doc.title() == null ? "" : doc.title());
        map.put("body", doc.body() == null ? "" : doc.body());
        map.put("tags", doc.tags() == null ? "" : doc.tags());
        if (doc.courseId() != null) map.put("courseId", doc.courseId());
        if (doc.sectionId() != null) map.put("sectionId", doc.sectionId());
        if (doc.knowledgePointId() != null) map.put("knowledgePointId", doc.knowledgePointId());
        if (doc.sessionId() != null) map.put("sessionId", doc.sessionId());
        map.put("updatedAt", doc.updatedAt() == null ? "" : doc.updatedAt());
        return map;
    }

    private String effectiveAnalyzer() {
        String a = properties.getAnalyzer() == null ? "" : properties.getAnalyzer().trim();
        return a.isEmpty() ? "slp_cn_analyzer" : a;
    }

    private static String normalizeBaseUrl(String uris) {
        if (uris == null || uris.isBlank()) return "http://127.0.0.1:9200";
        String first = uris.split(",")[0].trim();
        while (first.endsWith("/")) first = first.substring(0, first.length() - 1);
        return first;
    }

    private static String encodePathSegment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static Long nullableLong(JsonNode node, String field) {
        JsonNode child = node.path(field);
        return child.isMissingNode() || child.isNull() ? null : child.asLong();
    }
}
