package edu.wfust.learning.platform.knowledge;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.platform.config.TraceIdFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;

@Component
public class PythonGraphClient {
    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";
    private final RestClient client;
    private final int spaceId;
    private final String internalToken;

    @Autowired
    public PythonGraphClient(@Value("${python.knowledge.base-url:http://127.0.0.1:8999}") String baseUrl,
                             @Value("${python.knowledge.graph-connect-timeout:3s}") Duration connectTimeout,
                             @Value("${python.knowledge.graph-read-timeout:20s}") Duration readTimeout,
                             @Value("${python.knowledge.space-id:1}") int spaceId,
                             @Value("${python.knowledge.internal-token:}") String internalToken) {
        if (baseUrl == null || baseUrl.isBlank() || connectTimeout == null || connectTimeout.isZero() || connectTimeout.isNegative()
                || readTimeout == null || readTimeout.isZero() || readTimeout.isNegative() || spaceId < 1)
            throw new IllegalArgumentException("Python graph client timeout configuration is invalid");
        this.spaceId = spaceId;
        this.internalToken = internalToken == null ? "" : internalToken.trim();
        var factory = TraceIdFilter.http11RequestFactory(connectTimeout, readTimeout);
        this.client = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .requestInterceptor(TraceIdFilter.tracePropagationInterceptor())
                .build();
    }

    public PythonGraphClient(String baseUrl, Duration connectTimeout, Duration readTimeout, int spaceId) {
        this(baseUrl, connectTimeout, readTimeout, spaceId, "");
    }

    public PythonGraphClient(String baseUrl, Duration connectTimeout, Duration readTimeout) {
        this(baseUrl, connectTimeout, readTimeout, 1, "");
    }

    public PythonGraphClient(String baseUrl) {
        this(baseUrl, Duration.ofSeconds(3), Duration.ofSeconds(20), 1, "");
    }

    public int spaceId() {
        return spaceId;
    }

    public PythonGraphResponse retrieve(String entity, int topK) {
        if (entity == null || entity.isBlank()) throw new IllegalArgumentException("entity must not be blank");
        PythonGraphRequest request = new PythonGraphRequest(entity, List.of(entity), List.of(), List.of(), null, spaceId, Math.min(200, Math.max(1, topK)));
        try {
            PythonGraphResponse response = client.post().uri("/api/knowledge/retrieve").body(request)
                    .retrieve().body(PythonGraphResponse.class);
            if (response == null || response.triples() == null
                    || response.triples().stream().anyMatch(triple -> triple == null || triple.subject() == null
                    || triple.predicate() == null || triple.object() == null || !Double.isFinite(triple.score())))
                throw unavailable(null);
            return response;
        } catch (KnowledgeGraphUnavailableException failure) { throw failure; }
        catch (RestClientException failure) { throw unavailable(failure); }
        catch (RuntimeException failure) { throw unavailable(failure); }
    }

    public boolean isAvailable() {
        try {
            return client.get().uri("/health")
                    .exchange((request, response) -> response.getStatusCode().is2xxSuccessful());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * 受控写入指定可写图空间（仅允许 spaceId == 3），透传 X-Internal-Token 与全链路 X-Request-Id。
     */
    public TriplesUpsertResponse upsertTriples(int targetSpaceId, String subjectName, List<TripleUpsertItem> triples) {
        if (targetSpaceId != 3) {
            throw new IllegalArgumentException("仅允许向受控课程图空间 3 写入三元组");
        }
        if (triples == null || triples.isEmpty()) {
            return new TriplesUpsertResponse(targetSpaceId, 0, 0, 0, List.of(), List.of());
        }
        if (internalToken.isBlank()) {
            throw new KnowledgeGraphUnavailableException("未配置 PYTHON_BRIDGE_INTERNAL_TOKEN，无法写入图谱服务。", null);
        }
        TriplesUpsertRequest request = new TriplesUpsertRequest(targetSpaceId, subjectName, triples);
        try {
            TriplesUpsertResponse response = client.post()
                    .uri("/internal/knowledge/triples/upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(INTERNAL_TOKEN_HEADER, internalToken)
                    .body(request)
                    .retrieve()
                    .body(TriplesUpsertResponse.class);
            if (response == null) {
                throw unavailable(null);
            }
            return response;
        } catch (KnowledgeGraphUnavailableException failure) {
            throw failure;
        } catch (RestClientException failure) {
            throw unavailable(failure);
        } catch (RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    public record TripleUpsertItem(
            String subject,
            String predicate,
            String object,
            String sourceDocument,
            String section,
            List<Integer> slideNumbers,
            String evidenceQuote,
            String subjectName
    ) { }

    public record TriplesUpsertRequest(int spaceId, String subjectName, List<TripleUpsertItem> triples) { }

    public record FailedTripleItem(String subject, String predicate, String object, String reason) { }

    public record TriplesUpsertResponse(
            int spaceId,
            int insertedVertices,
            int insertedEdges,
            int skippedDuplicates,
            List<FailedTripleItem> failedItems,
            List<String> affectedEntities
    ) { }

    public record PythonGraphRequest(String question, List<String> entities, List<String> historyEntities,
                                     List<String> historyMessages, String relation, Integer spaceId, Integer topK) { }

    public record TripleQualifier(String kind, String text) { }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record TripleProvenance(
            String sourceDocument,
            String section,
            List<Integer> slideNumbers,
            String evidenceQuote,
            List<TripleQualifier> qualifiers,
            String subjectId,
            String subjectName
    ) {
        public TripleProvenance(
                String sourceDocument,
                String section,
                List<Integer> slideNumbers,
                String evidenceQuote,
                List<TripleQualifier> qualifiers
        ) {
            this(sourceDocument, section, slideNumbers, evidenceQuote, qualifiers, null, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Triple(String subject, String predicate, String object, double score, TripleProvenance provenance) {
        public Triple(String subject, String predicate, String object, double score) {
            this(subject, predicate, object, score, null);
        }
    }

    public record PythonGraphResponse(String question, List<?> entities, List<Triple> triples, String prompt,
                                      boolean hasEvidence, String promptTemplate) { }

    private KnowledgeGraphUnavailableException unavailable(Throwable cause) {
        return new KnowledgeGraphUnavailableException("知识图谱服务暂不可用，请确认 Python Bridge 与图数据库已启动。", cause);
    }

    static final class KnowledgeGraphUnavailableException extends RestClientException {
        KnowledgeGraphUnavailableException(String message, Throwable cause) { super(message, cause); }
    }
}
