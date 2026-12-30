package edu.wfust.learning.platform.system;

import edu.wfust.learning.platform.knowledge.PythonGraphClient;
import edu.wfust.learning.platform.search.ElasticsearchRestClient;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

@Service
public class SystemStatusService {
    private static final List<Descriptor> DESCRIPTORS = List.of(
            new Descriptor("mysql", "MySQL", "课程、题库和学习记录无法读写"),
            new Descriptor("redis", "Redis", "推荐读取可能变慢，课程和题库仍可使用"),
            new Descriptor("rabbitmq", "RabbitMQ", "掌握度异步更新可能延迟，答题记录仍可提交"),
            new Descriptor("knowledge", "Python Bridge / 知识图谱", "知识图谱和图谱增强问答暂不可用，课程和题库仍可使用"),
            new Descriptor("ai", "大模型服务", "AI 助教和问答实验暂不可用，课程和题库仍可使用")
    );

    private static final Descriptor ELASTICSEARCH_DESCRIPTOR = new Descriptor(
            "elasticsearch",
            "Elasticsearch 全文检索",
            "全文高亮检索已自动降级为 MySQL 查询，课程和笔记仍可使用"
    );

    private static final Duration DEFAULT_SNAPSHOT_TTL = Duration.ofSeconds(5);

    private record CachedSnapshot(Instant expiresAt, Status status) { }

    private final Map<String, Supplier<Boolean>> probes;
    private final Clock clock;
    private final Duration snapshotTtl;
    private final ReentrantLock refreshLock = new ReentrantLock();
    private volatile CachedSnapshot cachedSnapshot;
    private ElasticsearchRestClient elasticsearchClient;

    @Autowired(required = false)
    void setElasticsearchClient(ElasticsearchRestClient elasticsearchClient) {
        this.elasticsearchClient = elasticsearchClient;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SystemStatusService(DataSource dataSource, StringRedisTemplate redis, RabbitTemplate rabbit,
                               PythonGraphClient knowledge,
                               @Value("${ai.service.base-url:http://127.0.0.1:8082}") String aiBaseUrl) {
        var factory = edu.wfust.learning.platform.config.TraceIdFilter.http11RequestFactory(
                java.time.Duration.ofSeconds(2), java.time.Duration.ofSeconds(3));
        RestClient aiClient = RestClient.builder()
                .baseUrl(aiBaseUrl)
                .requestFactory(factory)
                .requestInterceptor(edu.wfust.learning.platform.config.TraceIdFilter.tracePropagationInterceptor())
                .build();
        this.probes = Map.of(
                "mysql", () -> mysqlUp(dataSource),
                "redis", () -> redisUp(redis),
                "rabbitmq", () -> rabbitUp(rabbit),
                "knowledge", knowledge::isAvailable,
                "ai", () -> httpUp(aiClient)
        );
        this.clock = Clock.systemUTC();
        this.snapshotTtl = DEFAULT_SNAPSHOT_TTL;
    }

    SystemStatusService(Map<String, Supplier<Boolean>> probes, Clock clock) {
        this(probes, clock, Duration.ZERO);
    }

    SystemStatusService(Map<String, Supplier<Boolean>> probes, Clock clock, Duration snapshotTtl) {
        this.probes = Map.copyOf(probes);
        this.clock = clock;
        this.snapshotTtl = snapshotTtl == null ? Duration.ZERO : snapshotTtl;
    }

    public Status current() {
        if (!snapshotTtl.isZero() && !snapshotTtl.isNegative()) {
            Instant now = Instant.now(clock);
            CachedSnapshot snap = cachedSnapshot;
            if (snap != null && now.isBefore(snap.expiresAt())) {
                return snap.status();
            }
            refreshLock.lock();
            try {
                now = Instant.now(clock);
                snap = cachedSnapshot;
                if (snap != null && now.isBefore(snap.expiresAt())) {
                    return snap.status();
                }
                Status fresh = computeCurrent();
                cachedSnapshot = new CachedSnapshot(now.plus(snapshotTtl), fresh);
                return fresh;
            } finally {
                refreshLock.unlock();
            }
        }
        return computeCurrent();
    }

    private Status computeCurrent() {
        var list = new java.util.ArrayList<Dependency>(DESCRIPTORS.size() + 1);
        for (Descriptor descriptor : DESCRIPTORS) {
            list.add(new Dependency(descriptor.key(), descriptor.label(), safeProbe(descriptor.key()), descriptor.impact()));
        }
        if (elasticsearchClient != null && elasticsearchClient.isEnabled()) {
            boolean esUp = false;
            try {
                esUp = elasticsearchClient.isHealthy();
            } catch (RuntimeException ignored) {
                esUp = false;
            }
            list.add(new Dependency(
                    ELASTICSEARCH_DESCRIPTOR.key(),
                    ELASTICSEARCH_DESCRIPTOR.label(),
                    esUp ? "UP" : "DOWN",
                    ELASTICSEARCH_DESCRIPTOR.impact()
            ));
        }
        List<Dependency> dependencies = List.copyOf(list);
        String overall = dependencies.stream().anyMatch(dependency -> dependency.key().equals("mysql") && dependency.isDown())
                ? "DOWN"
                : dependencies.stream().anyMatch(Dependency::isDown) ? "DEGRADED" : "UP";
        return new Status(overall, Instant.now(clock), dependencies);
    }

    private String safeProbe(String key) {
        try {
            return Boolean.TRUE.equals(probes.getOrDefault(key, () -> false).get()) ? "UP" : "DOWN";
        } catch (RuntimeException ignored) {
            return "DOWN";
        }
    }

    private static boolean mysqlUp(DataSource dataSource) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            return connection.isValid(2);
        } catch (Exception ignored) {
            return false;
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    private static boolean redisUp(StringRedisTemplate redis) {
        if (redis.getConnectionFactory() == null) return false;
        var connection = redis.getConnectionFactory().getConnection();
        try {
            return "PONG".equalsIgnoreCase(connection.ping());
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            connection.close();
        }
    }

    private static boolean rabbitUp(RabbitTemplate rabbit) {
        try {
            return Boolean.TRUE.equals(rabbit.execute(channel -> channel != null && channel.isOpen()));
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static boolean httpUp(RestClient client) {
        try {
            return client.get().uri("/actuator/health")
                    .exchange((request, response) -> response.getStatusCode().is2xxSuccessful());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private record Descriptor(String key, String label, String impact) { }

    public record Status(String overallStatus, Instant checkedAt, List<Dependency> dependencies) { }

    public record Dependency(String key, String label, String status, String impact) {
        private boolean isDown() { return !"UP".equals(status); }
    }
}
