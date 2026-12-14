package edu.wfust.learning.platform.knowledge;

import edu.wfust.learning.platform.cache.RedisCacheClient;
import edu.wfust.learning.platform.cache.RedisKeys;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;

@RestController
@RequestMapping("/api/knowledge")
@Validated
@PreAuthorize("hasRole('STUDENT')")
public class KnowledgeController {
    private static final Duration GRAPH_CACHE_TTL = Duration.ofMinutes(10);

    private final PythonGraphClient graphClient;
    private final RedisCacheClient cache;

    public KnowledgeController(PythonGraphClient graphClient) {
        this(graphClient, (RedisCacheClient) null);
    }

    KnowledgeController(PythonGraphClient graphClient, RedisCacheClient cache) {
        this.graphClient = graphClient;
        this.cache = cache;
    }

    @Autowired
    public KnowledgeController(PythonGraphClient graphClient, ObjectProvider<RedisCacheClient> cacheProvider) {
        this(graphClient, cacheProvider == null ? null : cacheProvider.getIfAvailable());
    }

    @GetMapping("/graph")
    public GraphResponse graph(@RequestParam @NotBlank @Size(max = 160) String entity) {
        String trimmed = entity.trim();
        String cacheKey = RedisKeys.graphEntity(graphClient.spaceId(), trimmed);
        if (cache != null) {
            var cached = cache.get(cacheKey, GraphResponse.class);
            if (cached.isPresent() && cached.get().available() && cached.get().nodes() != null && !cached.get().nodes().isEmpty()) {
                return cached.get();
            }
        }

        var result = graphClient.retrieve(trimmed, 200);
        var nodes = new LinkedHashMap<String, GraphResponse.GraphNode>();
        var edges = result.triples() == null ? List.<PythonGraphClient.Triple>of() : result.triples().stream()
                .filter(t -> t.subject() != null && !t.subject().isBlank() && t.object() != null && !t.object().isBlank() && t.predicate() != null && !t.predicate().isBlank()).toList();
        var unique = new LinkedHashMap<List<String>, GraphResponse.GraphEdge>();
        for (var triple : edges) {
            nodes.putIfAbsent(triple.subject(), new GraphResponse.GraphNode(triple.subject(), triple.subject(), "knowledge"));
            nodes.putIfAbsent(triple.object(), new GraphResponse.GraphNode(triple.object(), triple.object(), "knowledge"));
            List<String> key = List.of(triple.subject(), triple.predicate(), triple.object());
            var edge = new GraphResponse.GraphEdge(triple.subject(), triple.object(), triple.predicate(), Double.isFinite(triple.score()) ? triple.score() : 0);
            unique.merge(key, edge, (oldValue,newValue) -> oldValue.score() >= newValue.score() ? oldValue : newValue);
        }
        List<GraphResponse.GraphEdge> graphEdges = List.copyOf(unique.values());
        GraphResponse response = new GraphResponse(List.copyOf(nodes.values()), graphEdges, edges, true);
        // 严禁缓存空结果或失败降级数据，仅缓存真实有效的图谱检索响应
        if (cache != null && response.available() && !response.nodes().isEmpty()) {
            cache.set(cacheKey, response, GRAPH_CACHE_TTL);
        }
        return response;
    }
}
