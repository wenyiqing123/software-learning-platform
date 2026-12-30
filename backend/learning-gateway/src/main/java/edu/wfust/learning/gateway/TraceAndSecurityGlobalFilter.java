package edu.wfust.learning.gateway;

import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.common.DeadlineHeaders;
import edu.wfust.learning.common.TraceHeaders;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * 网关全局追踪与安全响应头过滤器：
 * 1) 清洗/生成 X-Request-Id 并向下游服务透传与回写客户端；
 * 2) 统一补充基础安全响应头（nosniff、DENY、Referrer-Policy）；
 * 3) 记录慢请求（>3000ms）与 5xx 服务端异常摘要日志。
 */
@Component
public class TraceAndSecurityGlobalFilter implements GlobalFilter, Ordered {
    public static final String ATTR_TRACE_ID = "slp.traceId";
    private static final long SLOW_REQUEST_THRESHOLD_MS = 3000L;
    private static final Duration AI_DEADLINE_BUDGET = Duration.ofSeconds(180);
    private static final Duration API_DEADLINE_BUDGET = Duration.ofSeconds(30);
    private static final Logger log = LoggerFactory.getLogger(TraceAndSecurityGlobalFilter.class);
    private final Clock clock;

    public TraceAndSecurityGlobalFilter() {
        this(Clock.systemUTC());
    }

    TraceAndSecurityGlobalFilter(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        long startedNanos = System.nanoTime();
        String traceId = TraceHeaders.sanitizeOrGenerate(exchange.getRequest().getHeaders().getFirst(TraceHeaders.REQUEST_ID));
        exchange.getAttributes().put(ATTR_TRACE_ID, traceId);
        String path = exchange.getRequest().getURI().getPath();
        Duration budget = (path != null && path.startsWith("/api/ai/")) ? AI_DEADLINE_BUDGET : API_DEADLINE_BUDGET;
        String deadlineEpochMs = DeadlineHeaders.issueDeadline(clock, budget);

        ServerHttpRequest mutatedRequest = exchange.getRequest().mutate()
                .headers(headers -> {
                    headers.set(TraceHeaders.REQUEST_ID, traceId);
                    headers.remove(DeadlineHeaders.HEADER);
                    headers.set(DeadlineHeaders.HEADER, deadlineEpochMs);
                    headers.remove(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER);
                    headers.remove("X-Internal-Token");
                })
                .build();
        ServerWebExchange mutatedExchange = exchange.mutate().request(mutatedRequest).build();

        HttpHeaders responseHeaders = mutatedExchange.getResponse().getHeaders();
        responseHeaders.set(TraceHeaders.REQUEST_ID, traceId);
        responseHeaders.set("X-Content-Type-Options", "nosniff");
        responseHeaders.set("X-Frame-Options", "DENY");
        responseHeaders.set("Referrer-Policy", "strict-origin-when-cross-origin");

        return chain.filter(mutatedExchange).doFinally(signal -> {
            long elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            HttpStatusCode status = mutatedExchange.getResponse().getStatusCode();
            int code = status == null ? 0 : status.value();
            if (code >= 500 || elapsedMs > SLOW_REQUEST_THRESHOLD_MS) {
                log.warn("Gateway traceId={} method={} path={} status={} elapsedMs={}",
                        traceId,
                        mutatedRequest.getMethod(),
                        mutatedRequest.getURI().getPath(),
                        code,
                        elapsedMs);
            }
        });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
