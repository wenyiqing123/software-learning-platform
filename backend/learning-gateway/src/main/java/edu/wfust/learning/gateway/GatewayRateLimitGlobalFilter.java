package edu.wfust.learning.gateway;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 网关轻量级固定窗口限流过滤器：
 * 基于有界内存计数器按「客户端 IP + 接口分组」进行分钟级限流，适配低内存容器部署，
 * 对 /actuator 探针端点豁免，超限时返回标准 429 JSON 错误与 Retry-After 响应头。
 */
@Component
public class GatewayRateLimitGlobalFilter implements GlobalFilter, Ordered {
    private static final long WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_BUCKETS = 4096;

    private final boolean enabled;
    private final int authPerMinute;
    private final int aiPerMinute;
    private final int apiPerMinute;
    private final int ttsPerMinute;
    private final Clock clock;
    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();

    @Autowired
    public GatewayRateLimitGlobalFilter(
            @Value("${gateway.rate-limit.enabled:true}") boolean enabled,
            @Value("${gateway.rate-limit.auth-per-minute:60}") int authPerMinute,
            @Value("${gateway.rate-limit.ai-per-minute:60}") int aiPerMinute,
            @Value("${gateway.rate-limit.api-per-minute:600}") int apiPerMinute,
            @Value("${gateway.rate-limit.tts-per-minute:180}") int ttsPerMinute) {
        this(enabled, authPerMinute, aiPerMinute, apiPerMinute, ttsPerMinute, Clock.systemUTC());
    }

    GatewayRateLimitGlobalFilter(boolean enabled, int authPerMinute, int aiPerMinute, int apiPerMinute, Clock clock) {
        this(enabled, authPerMinute, aiPerMinute, apiPerMinute, 180, clock);
    }

    GatewayRateLimitGlobalFilter(
            boolean enabled,
            int authPerMinute,
            int aiPerMinute,
            int apiPerMinute,
            int ttsPerMinute,
            Clock clock) {
        this.enabled = enabled;
        this.authPerMinute = Math.max(1, authPerMinute);
        this.aiPerMinute = Math.max(1, aiPerMinute);
        this.apiPerMinute = Math.max(1, apiPerMinute);
        this.ttsPerMinute = Math.max(1, ttsPerMinute);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!enabled) {
            return chain.filter(exchange);
        }
        String path = exchange.getRequest().getURI().getPath();
        if (path == null || path.startsWith("/actuator")) {
            return chain.filter(exchange);
        }

        RouteGroup group = resolveGroup(path);
        int limit = limitFor(group);
        long nowMillis = clock.millis();
        long currentWindow = nowMillis / WINDOW_MILLIS;

        cleanupIfOversized(currentWindow);

        String bucketKey = resolveClientIp(exchange) + "|" + group.name();
        WindowBucket bucket = buckets.compute(bucketKey, (key, existing) -> {
            if (existing == null || existing.windowIndex != currentWindow) {
                return new WindowBucket(currentWindow);
            }
            return existing;
        });

        if (bucket.counter.incrementAndGet() <= limit) {
            return chain.filter(exchange);
        }

        long retryAfterSeconds = Math.max(1L, ((currentWindow + 1) * WINDOW_MILLIS - nowMillis + 999L) / 1000L);
        String traceId = resolveTraceId(exchange);
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        exchange.getResponse().getHeaders().set("Retry-After", String.valueOf(retryAfterSeconds));
        exchange.getResponse().getHeaders().set(TraceHeaders.REQUEST_ID, traceId);

        String payload = "{\"code\":\"" + ErrorCodes.RATE_LIMITED
                + "\",\"message\":\"请求过于频繁，请稍后再试\",\"traceId\":\"" + escapeJson(traceId) + "\"}";
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(payload.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    private void cleanupIfOversized(long currentWindow) {
        if (buckets.size() <= MAX_TRACKED_BUCKETS) {
            return;
        }
        buckets.entrySet().removeIf(entry -> entry.getValue().windowIndex < currentWindow);
        if (buckets.size() > MAX_TRACKED_BUCKETS) {
            buckets.clear();
        }
    }

    private int limitFor(RouteGroup group) {
        return switch (group) {
            case AUTH -> authPerMinute;
            case AI -> aiPerMinute;
            case TTS -> ttsPerMinute;
            case API -> apiPerMinute;
        };
    }

    private static RouteGroup resolveGroup(String path) {
        if ("/api/auth/login".equals(path) || "/api/auth/register".equals(path)) {
            return RouteGroup.AUTH;
        }
        if (path.startsWith("/api/tts")) {
            return RouteGroup.TTS;
        }
        if (path.startsWith("/api/ai") || path.startsWith("/api/files")) {
            return RouteGroup.AI;
        }
        return RouteGroup.API;
    }

    private static String resolveClientIp(ServerWebExchange exchange) {
        String forwardedFor = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            int comma = forwardedFor.indexOf(',');
            String first = (comma >= 0 ? forwardedFor.substring(0, comma) : forwardedFor).trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        if (remote != null && remote.getAddress() != null) {
            return remote.getAddress().getHostAddress();
        }
        return "unknown";
    }

    private static String resolveTraceId(ServerWebExchange exchange) {
        Object attr = exchange.getAttribute(TraceAndSecurityGlobalFilter.ATTR_TRACE_ID);
        if (attr instanceof String value && !value.isBlank()) {
            return value;
        }
        return TraceHeaders.sanitizeOrGenerate(exchange.getRequest().getHeaders().getFirst(TraceHeaders.REQUEST_ID));
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    private enum RouteGroup {
        AUTH, AI, TTS, API
    }

    private static final class WindowBucket {
        final long windowIndex;
        final AtomicInteger counter = new AtomicInteger(0);

        WindowBucket(long windowIndex) {
            this.windowIndex = windowIndex;
        }
    }
}
