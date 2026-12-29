package edu.wfust.learning.ai.agent.eval;

import edu.wfust.learning.common.pedagogy.StudentSimulacraEngine;
import edu.wfust.learning.common.pedagogy.StudentSimulacraEngine.SimulacraReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Semaphore;

/**
 * Classroom Simulacra 多画像模拟学生多轮策略压测服务（管理端观测台）。
 * 严格使用单键 Redis slp:as:eval:simulacra:latest（GET / SET EX 24h）缓存最新仿真结果，Semaphore(1) 防重入。
 */
@Service
public class StudentSimulacraService {
    private static final Logger log = LoggerFactory.getLogger(StudentSimulacraService.class);
    static final String CACHE_KEY = "slp:as:eval:simulacra:latest";
    static final Duration CACHE_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Semaphore runGuard = new Semaphore(1);
    private volatile SimulacraReport memoryLatest;

    public StudentSimulacraService() {
        this((StringRedisTemplate) null, new ObjectMapper(), Clock.systemUTC());
    }

    @Autowired
    public StudentSimulacraService(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper
    ) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), objectMapper, Clock.systemUTC());
    }

    public StudentSimulacraService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public record SimulacraEnvelope(boolean available, SimulacraReport report) {
    }

    public SimulacraEnvelope getLatest() {
        if (memoryLatest != null) {
            return new SimulacraEnvelope(true, memoryLatest);
        }
        if (redisTemplate != null) {
            try {
                String raw = redisTemplate.opsForValue().get(CACHE_KEY);
                if (raw != null && !raw.isBlank()) {
                    SimulacraReport parsed = objectMapper.readValue(raw, SimulacraReport.class);
                    if (parsed != null) {
                        memoryLatest = parsed;
                        return new SimulacraEnvelope(true, parsed);
                    }
                }
            } catch (RuntimeException ex) {
                log.debug("Failed to read simulacra snapshot from Redis: {}", ex.getMessage());
            }
        }
        return new SimulacraEnvelope(false, null);
    }

    public SimulacraEnvelope runSimulation() {
        if (!runGuard.tryAcquire()) {
            return getLatest();
        }
        try {
            SimulacraReport report = StudentSimulacraEngine.runSimulation(
                    StudentSimulacraEngine.DEFAULT_PERSONAS, clock.instant());
            memoryLatest = report;
            if (redisTemplate != null) {
                try {
                    String json = objectMapper.writeValueAsString(report);
                    redisTemplate.opsForValue().set(CACHE_KEY, json, CACHE_TTL);
                } catch (RuntimeException ex) {
                    log.debug("Failed to persist simulacra snapshot to Redis: {}", ex.getMessage());
                }
            }
            return new SimulacraEnvelope(true, report);
        } finally {
            runGuard.release();
        }
    }
}
