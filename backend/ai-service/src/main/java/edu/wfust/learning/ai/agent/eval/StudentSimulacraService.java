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
    private final edu.wfust.learning.ai.agent.AgentObservabilityStore observabilityStore;
    private final Semaphore runGuard = new Semaphore(1);
    private volatile SimulacraReport memoryLatest;

    public StudentSimulacraService() {
        this((StringRedisTemplate) null, new ObjectMapper(), Clock.systemUTC(), null);
    }

    @Autowired
    public StudentSimulacraService(
            ObjectProvider<StringRedisTemplate> redisProvider,
            ObjectMapper objectMapper,
            ObjectProvider<edu.wfust.learning.ai.agent.AgentObservabilityStore> observabilityProvider
    ) {
        this(redisProvider == null ? null : redisProvider.getIfAvailable(), objectMapper, Clock.systemUTC(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable());
    }

    public StudentSimulacraService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this(redisTemplate, objectMapper, clock, null);
    }

    public StudentSimulacraService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            Clock clock,
            edu.wfust.learning.ai.agent.AgentObservabilityStore observabilityStore
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.observabilityStore = observabilityStore;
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
        long startNanos = System.nanoTime();
        if (!runGuard.tryAcquire()) {
            return getLatest();
        }
        try {
            // 直驱生产级 AdaptiveMetacognitiveScaffoldPolicy 无状态评估决策器，消除仿真与线上策略脱钩
            var livePolicy = new edu.wfust.learning.ai.agent.scaffold.AdaptiveMetacognitiveScaffoldPolicy(null);
            StudentSimulacraEngine.PolicyActionResolver liveResolver = (u, l, probeStreak, turn, persona, armKey) -> {
                String question = l >= 0.62
                        ? "我有点卡住了不太明白，请给我讲清楚核心原理"
                        : (persona.hasMisconception() ? "软件设计是不是前置于需求分析？" : "为什么需要这个工程原则？");
                var req = new edu.wfust.learning.ai.AnswerRequest(question, edu.wfust.learning.ai.QaMode.RANKED);
                var signal = new edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal(
                        persona.prereqGap() ? "FOUNDATION_WEAK" : "DEVELOPING",
                        persona.prereqGap() ? "基础薄弱" : "稳步提升",
                        persona.prereqGap() ? "RED" : "YELLOW",
                        "需求分析",
                        u,
                        persona.prereqGap(),
                        java.util.List.of(),
                        l >= 0.60,
                        l >= 0.60 ? "STEPWISE" : "STANDARD",
                        "simulacra"
                );
                var decision = livePolicy.evaluate(
                        req,
                        "__simulacra__",
                        "sim-" + persona.personaCode() + "-" + turn,
                        null,
                        false,
                        false,
                        java.util.List.of(new edu.wfust.learning.ai.client.PythonTriple("需求分析", "前置于", "软件设计", 0.92)),
                        signal,
                        java.util.List.of()
                );
                if (probeStreak >= 2 || l >= 0.60) {
                    return "BUDGET_BAILOUT_EXPLAIN";
                }
                if (decision != null && decision.pedagogicalMove() != null) {
                    return decision.pedagogicalMove().name();
                }
                return "TARGETED_LINK_PROBE";
            };
            SimulacraReport report = StudentSimulacraEngine.runSimulation(
                    StudentSimulacraEngine.DEFAULT_PERSONAS, clock.instant(), liveResolver);
            memoryLatest = report;
            if (redisTemplate != null) {
                try {
                    String json = objectMapper.writeValueAsString(report);
                    redisTemplate.opsForValue().set(CACHE_KEY, json, CACHE_TTL);
                } catch (RuntimeException ex) {
                    log.debug("Failed to persist simulacra snapshot to Redis: {}", ex.getMessage());
                }
            }
            if (observabilityStore != null) {
                observabilityStore.recordPedagogyLabRun(
                        "SIMULACRA_BENCH", "模拟学生策略压测", 100, true, false,
                        (System.nanoTime() - startNanos) / 1_000_000L);
            }
            return new SimulacraEnvelope(true, report);
        } finally {
            runGuard.release();
        }
    }
}
