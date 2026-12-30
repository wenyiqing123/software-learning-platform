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

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 网关轻量级固定窗口限流过滤器：
 * - 仅当直连对端属于配置的可信反向代理时，才解析 X-Forwarded-For / X-Real-IP，防客户端伪造 IP 绕过限流；
 * - 桶数超限按过期窗口与低频优先淘汰至 75%，绝不全清活跃限流记录。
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
    private final List<IpSubnet> trustedProxySubnets;
    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicBoolean cleaning = new AtomicBoolean(false);
    private final AtomicLong lastCleanupMillis = new AtomicLong(0L);

    @Autowired
    public GatewayRateLimitGlobalFilter(
            @Value("${gateway.rate-limit.enabled:true}") boolean enabled,
            @Value("${gateway.rate-limit.auth-per-minute:60}") int authPerMinute,
            @Value("${gateway.rate-limit.ai-per-minute:60}") int aiPerMinute,
            @Value("${gateway.rate-limit.api-per-minute:600}") int apiPerMinute,
            @Value("${gateway.rate-limit.tts-per-minute:180}") int ttsPerMinute,
            @Value("${gateway.rate-limit.trusted-proxies:}") String trustedProxies) {
        this(enabled, authPerMinute, aiPerMinute, apiPerMinute, ttsPerMinute, Clock.systemUTC(), trustedProxies);
    }

    GatewayRateLimitGlobalFilter(boolean enabled, int authPerMinute, int aiPerMinute, int apiPerMinute, Clock clock) {
        this(enabled, authPerMinute, aiPerMinute, apiPerMinute, 180, clock, "");
    }

    GatewayRateLimitGlobalFilter(
            boolean enabled,
            int authPerMinute,
            int aiPerMinute,
            int apiPerMinute,
            int ttsPerMinute,
            Clock clock) {
        this(enabled, authPerMinute, aiPerMinute, apiPerMinute, ttsPerMinute, clock, "");
    }

    GatewayRateLimitGlobalFilter(
            boolean enabled,
            int authPerMinute,
            int aiPerMinute,
            int apiPerMinute,
            int ttsPerMinute,
            Clock clock,
            String trustedProxies) {
        this.enabled = enabled;
        this.authPerMinute = Math.max(1, authPerMinute);
        this.aiPerMinute = Math.max(1, aiPerMinute);
        this.apiPerMinute = Math.max(1, apiPerMinute);
        this.ttsPerMinute = Math.max(1, ttsPerMinute);
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.trustedProxySubnets = parseTrustedProxies(trustedProxies);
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

        cleanupIfOversized(currentWindow, nowMillis);

        String authUserId = exchange.getAttribute("slp.auth.userId");
        String principalKey = (authUserId != null && !authUserId.isBlank())
                ? ("user:" + authUserId)
                : resolveClientIp(exchange);
        String bucketKey = principalKey + "|" + group.name();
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

    private void cleanupIfOversized(long currentWindow, long nowMillis) {
        if (buckets.size() <= MAX_TRACKED_BUCKETS) {
            return;
        }
        long prev = lastCleanupMillis.get();
        if (nowMillis - prev < 1_000L || !cleaning.compareAndSet(false, true)) {
            return;
        }
        try {
            lastCleanupMillis.set(nowMillis);
            buckets.entrySet().removeIf(entry -> entry.getValue().windowIndex < currentWindow);
            if (buckets.size() <= MAX_TRACKED_BUCKETS) {
                return;
            }
            int targetKeep = (MAX_TRACKED_BUCKETS * 3) / 4;
            int toEvict = buckets.size() - targetKeep;
            List<Map.Entry<String, WindowBucket>> snapshot = new ArrayList<>(buckets.entrySet());
            snapshot.sort(Comparator
                    .<Map.Entry<String, WindowBucket>>comparingLong(e -> e.getValue().windowIndex)
                    .thenComparingInt(e -> e.getValue().counter.get()));
            for (int i = 0; i < snapshot.size() && toEvict > 0; i++) {
                Map.Entry<String, WindowBucket> victim = snapshot.get(i);
                if (buckets.remove(victim.getKey(), victim.getValue())) {
                    toEvict--;
                }
            }
        } finally {
            cleaning.set(false);
        }
    }

    int trackedBucketCount() {
        return buckets.size();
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
        if ("/api/auth/login".equals(path) || "/api/auth/register".equals(path)
                || "/api/auth/refresh".equals(path) || "/api/auth/logout".equals(path)) {
            return RouteGroup.AUTH;
        }
        if (path.startsWith("/api/tts")) {
            return RouteGroup.TTS;
        }
        // 零模型成本静态配置/个人只读列表不占用高成本 LLM 的 AI 限流桶
        if ("/api/ai/code-clinic/cases".equals(path)
                || "/api/ai/debate/topics".equals(path)
                || "/api/ai/blackbox-lab/cases".equals(path)
                || "/api/ai/srs-clinic/cases".equals(path)
                || "/api/ai/memory".equals(path)
                || "/api/ai/memory/dialogue-trajectory".equals(path)) {
            return RouteGroup.API;
        }
        if (path.startsWith("/api/ai") || path.startsWith("/api/files")) {
            return RouteGroup.AI;
        }
        return RouteGroup.API;
    }

    private String resolveClientIp(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        String remoteIp = (remote != null && remote.getAddress() != null)
                ? remote.getAddress().getHostAddress()
                : "unknown";
        if (trustedProxySubnets.isEmpty() || !isTrustedProxy(remoteIp)) {
            return remoteIp;
        }

        String forwardedFor = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (forwardedFor != null && !forwardedFor.isBlank()) {
            String[] parts = forwardedFor.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String candidate = parts[i].trim();
                if (!candidate.isEmpty() && !isTrustedProxy(candidate)) {
                    return candidate;
                }
            }
        }

        String realIp = exchange.getRequest().getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            String trimmed = realIp.trim();
            if (!isTrustedProxy(trimmed)) {
                return trimmed;
            }
        }
        return remoteIp;
    }

    private boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank() || "unknown".equals(ip) || trustedProxySubnets.isEmpty()) {
            return false;
        }
        byte[] addressBytes;
        try {
            addressBytes = InetAddress.getByName(ip).getAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
        for (IpSubnet subnet : trustedProxySubnets) {
            if (subnet.matches(addressBytes)) {
                return true;
            }
        }
        return false;
    }

    private static List<IpSubnet> parseTrustedProxies(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<IpSubnet> parsed = new ArrayList<>();
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            try {
                parsed.add(IpSubnet.parse(trimmed));
            } catch (IllegalArgumentException | UnknownHostException ignored) {
                // 忽略格式错误的代理配置项，避免影响网关启动
            }
        }
        return List.copyOf(parsed);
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

    private record IpSubnet(byte[] networkBytes, int prefixBits) {
        static IpSubnet parse(String cidrOrIp) throws UnknownHostException {
            int slash = cidrOrIp.indexOf('/');
            String host = slash >= 0 ? cidrOrIp.substring(0, slash).trim() : cidrOrIp;
            byte[] bytes = InetAddress.getByName(host).getAddress();
            int maxBits = bytes.length * 8;
            int prefix = slash >= 0 ? Integer.parseInt(cidrOrIp.substring(slash + 1).trim()) : maxBits;
            if (prefix < 0 || prefix > maxBits) {
                throw new IllegalArgumentException("Invalid prefix length: " + cidrOrIp);
            }
            return new IpSubnet(bytes, prefix);
        }

        boolean matches(byte[] candidate) {
            if (candidate == null || candidate.length != networkBytes.length) {
                return false;
            }
            int fullBytes = prefixBits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != networkBytes[i]) {
                    return false;
                }
            }
            int remainingBits = prefixBits % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (candidate[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
        }
    }
}
