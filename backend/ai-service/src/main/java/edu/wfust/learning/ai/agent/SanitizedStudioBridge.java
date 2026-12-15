package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentObservabilityModels.RecentTraceItem;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.studio.StudioClient;
import io.agentscope.core.studio.StudioConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * AgentScope Studio 可选异步脱敏桥接层：
 * - 默认 agentscope.studio.enabled=false 时零线程、零连接、零初始化；
 * - 显式构造含完整协议/主机的 tracingUrl（规避 StudioManager.java:254 路径拼接缺陷）；
 * - 绝不调用 StudioManager.init() 或挂载全局未脱敏 StudioMessageHook；
 * - 使用有界队列异步发送严格去标识化摘要，队列满或 Studio 离线时静默降级绝不阻塞主链路。
 */
@Component
public class SanitizedStudioBridge implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(SanitizedStudioBridge.class);
    private static final long RETRY_BACKOFF_MS = 30_000L;
    private static final long LOG_THROTTLE_MS = 60_000L;
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._\\-]+");
    private static final Pattern API_KEY_PATTERN = Pattern.compile("\\bsk-[A-Za-z0-9_\\-]{8,}");

    interface StudioTransport {
        void registerRun(StudioConfig config, Duration timeout) throws Exception;

        void pushMessage(Msg msg, Duration timeout) throws Exception;

        void shutdown();
    }

    public record StudioHealthSnapshot(
            boolean enabled,
            String status,
            boolean urlConfigured,
            String project,
            long droppedReports,
            String lastReportAt,
            String lastErrorSummary
    ) {
    }

    private final AgentScopeProperties.Studio studioProps;
    private final StudioTransport transport;
    private final Clock clock;
    private final ArrayBlockingQueue<RecentTraceItem> queue;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean runRegistered = new AtomicBoolean(false);
    private final AtomicLong droppedReports = new AtomicLong(0L);
    private final AtomicLong lastConnectFailureAt = new AtomicLong(0L);
    private final AtomicLong lastWarnLogAt = new AtomicLong(0L);
    private final AtomicReference<String> status = new AtomicReference<>("DISABLED");
    private final AtomicReference<String> lastReportAt = new AtomicReference<>(null);
    private final AtomicReference<String> lastErrorSummary = new AtomicReference<>("");
    private final Thread workerThread;

    @Autowired
    public SanitizedStudioBridge(AgentScopeProperties properties) {
        this(properties, new DefaultStudioTransport(), Clock.systemUTC());
    }

    SanitizedStudioBridge(AgentScopeProperties properties, StudioTransport transport, Clock clock) {
        this.studioProps = properties == null || properties.getStudio() == null
                ? new AgentScopeProperties.Studio()
                : properties.getStudio();
        this.transport = transport == null ? new DefaultStudioTransport() : transport;
        this.clock = clock == null ? Clock.systemUTC() : clock;

        if (!studioProps.isEnabled()) {
            this.queue = null;
            this.workerThread = null;
            this.status.set("DISABLED");
            return;
        }
        if (!studioProps.hasValidStudioUrl()) {
            this.queue = null;
            this.workerThread = null;
            this.status.set("DEGRADED");
            this.lastErrorSummary.set("Studio 服务地址未配置有效 HTTP/HTTPS 协议，已安全降级");
            return;
        }

        this.queue = new ArrayBlockingQueue<>(studioProps.getQueueCapacity());
        this.status.set("CONNECTING");
        this.running.set(true);
        Thread worker = new Thread(this::drainLoop, "slp-studio-bridge");
        worker.setDaemon(true);
        worker.start();
        this.workerThread = worker;
    }

    /**
     * 非阻塞异步投递脱敏摘要至有界队列；禁用直接忽略，队列满直接丢弃计次。
     */
    public boolean publishAsync(RecentTraceItem item) {
        if (!studioProps.isEnabled() || item == null) {
            return false;
        }
        if (queue == null || !running.get()) {
            droppedReports.incrementAndGet();
            return false;
        }
        if (!queue.offer(item)) {
            droppedReports.incrementAndGet();
            return false;
        }
        return true;
    }

    public StudioHealthSnapshot healthSnapshot() {
        return new StudioHealthSnapshot(
                studioProps.isEnabled(),
                status.get(),
                studioProps.hasValidStudioUrl(),
                studioProps.getProject(),
                droppedReports.get(),
                lastReportAt.get(),
                lastErrorSummary.get()
        );
    }

    StudioConfig buildStudioConfig() {
        return StudioConfig.builder()
                .studioUrl(studioProps.getUrl())
                .tracingUrl(studioProps.resolvedTracingUrl())
                .project(studioProps.getProject())
                .runName(studioProps.getRunName())
                .maxRetries(0)
                .build();
    }

    static Msg buildSanitizedStudioMessage(RecentTraceItem item) {
        String safeTrace = scrubLine(item.traceId(), 64);
        String safeSession = scrubLine(item.anonSessionTag(), 32);
        String safeActivity = scrubLine(item.activityType(), 32);
        String safeEngine = scrubLine(item.engine(), 32);
        String safeStatus = scrubLine(item.status(), 24);
        String delegated = item.delegatedAgents() == null || item.delegatedAgents().isEmpty()
                ? "none"
                : scrubLine(String.join(",", item.delegatedAgents()), 96);

        StringBuilder summary = new StringBuilder(192);
        summary.append('[').append(safeActivity.isBlank() ? "AGENT_RUN" : safeActivity).append("] ")
                .append("traceId=").append(safeTrace.isBlank() ? "none" : safeTrace)
                .append(" session=").append(safeSession.isBlank() ? "STU-ANON" : safeSession)
                .append(" engine=").append(safeEngine.isBlank() ? "agentscope-v3" : safeEngine)
                .append(" socratic=").append(item.socraticMode())
                .append(" subAgents=").append(delegated)
                .append(" tools=").append(Math.max(0, item.toolCount()))
                .append(" durationMs=").append(Math.max(0L, item.durationMs()))
                .append(" tokens=").append(Math.max(0L, item.estimatedTokens()))
                .append(" status=").append(safeStatus.isBlank() ? "UNKNOWN" : safeStatus);
        if (item.hitlActionType() != null && !item.hitlActionType().isBlank()) {
            summary.append(" hitl=").append(scrubLine(item.hitlActionType(), 40));
            if (item.hitlOutcome() != null && !item.hitlOutcome().isBlank()) {
                summary.append('/').append(scrubLine(item.hitlOutcome(), 24));
            }
        }
        return AssistantMessage.builder()
                .name("TutorObservability")
                .textContent(summary.toString())
                .build();
    }

    private void drainLoop() {
        while (running.get() || (queue != null && !queue.isEmpty())) {
            try {
                RecentTraceItem item = queue.poll(300, TimeUnit.MILLISECONDS);
                if (item == null) {
                    continue;
                }
                forwardItemSafely(item);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable unexpected) {
                markDegraded(unexpected);
            }
        }
    }

    private void forwardItemSafely(RecentTraceItem item) {
        Duration timeout = Duration.ofMillis(studioProps.getTimeoutMs());
        long nowMs = clock.millis();
        if (!runRegistered.get()) {
            long lastFail = lastConnectFailureAt.get();
            if (lastFail > 0 && nowMs - lastFail < RETRY_BACKOFF_MS) {
                droppedReports.incrementAndGet();
                status.set("DEGRADED");
                return;
            }
            try {
                transport.registerRun(buildStudioConfig(), timeout);
                runRegistered.set(true);
                status.set("CONNECTED");
                lastErrorSummary.set("");
            } catch (Throwable ex) {
                runRegistered.set(false);
                lastConnectFailureAt.set(nowMs);
                droppedReports.incrementAndGet();
                markDegraded(ex);
                return;
            }
        }
        try {
            Msg safeMsg = buildSanitizedStudioMessage(item);
            transport.pushMessage(safeMsg, timeout);
            status.set("CONNECTED");
            lastReportAt.set(Instant.ofEpochMilli(clock.millis()).toString());
            lastErrorSummary.set("");
        } catch (Throwable ex) {
            runRegistered.set(false);
            lastConnectFailureAt.set(clock.millis());
            droppedReports.incrementAndGet();
            markDegraded(ex);
        }
    }

    private void markDegraded(Throwable error) {
        status.set("DEGRADED");
        String safeErr = sanitizeErrorSummary(error);
        lastErrorSummary.set(safeErr);
        long nowMs = clock.millis();
        long prevLog = lastWarnLogAt.get();
        if (nowMs - prevLog >= LOG_THROTTLE_MS && lastWarnLogAt.compareAndSet(prevLog, nowMs)) {
            log.warn("AgentScope Studio bridge degraded silently: {}", safeErr);
        }
    }

    private static String sanitizeErrorSummary(Throwable error) {
        if (error == null || error.getMessage() == null || error.getMessage().isBlank()) {
            return "Studio 服务暂不可达，已静默降级";
        }
        String scrubbed = scrubLine(error.getMessage(), 120);
        return scrubbed.isBlank() ? "Studio 上报失败，已静默降级" : scrubbed;
    }

    static String scrubLine(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        String clean = HitlProposalModels.scrubSensitiveText(raw);
        if (clean == null) {
            return "";
        }
        clean = BEARER_PATTERN.matcher(clean).replaceAll("Bearer [REDACTED]");
        clean = API_KEY_PATTERN.matcher(clean).replaceAll("[REDACTED_KEY]");
        clean = clean.replace("系统提示词", "[REDACTED]")
                .replaceAll("[\\r\\n\\t]+", " ")
                .trim();
        return clean.length() <= maxLen ? clean : clean.substring(0, maxLen);
    }

    @Override
    public void destroy() {
        running.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
        }
        try {
            transport.shutdown();
        } catch (Throwable ignored) {
            // 关闭期间静默忽略
        }
    }

    private static final class DefaultStudioTransport implements StudioTransport {
        private volatile StudioClient client;

        @Override
        public void registerRun(StudioConfig config, Duration timeout) {
            shutdown();
            StudioClient next = new StudioClient(config);
            next.registerRun().block(timeout);
            this.client = next;
        }

        @Override
        public void pushMessage(Msg msg, Duration timeout) {
            StudioClient active = this.client;
            if (active == null) {
                throw new IllegalStateException("Studio client is not initialized");
            }
            active.pushMessage(msg).block(timeout);
        }

        @Override
        public void shutdown() {
            StudioClient prev = this.client;
            this.client = null;
            if (prev != null) {
                prev.shutdown();
            }
        }
    }
}
