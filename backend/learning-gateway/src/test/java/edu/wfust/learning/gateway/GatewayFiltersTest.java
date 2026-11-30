package edu.wfust.learning.gateway;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayFiltersTest {

    @Test
    void sanitizesUnsafeRequestIdPropagatesDownstreamAndAddsSecurityHeaders() {
        var filter = new TraceAndSecurityGlobalFilter();
        var request = MockServerHttpRequest.get("/api/courses")
                .header(TraceHeaders.REQUEST_ID, "bad\r\ninjection")
                .build();
        var exchange = MockServerWebExchange.from(request);
        AtomicReference<String> downstreamTraceId = new AtomicReference<>();

        GatewayFilterChain chain = mutated -> {
            downstreamTraceId.set(mutated.getRequest().getHeaders().getFirst(TraceHeaders.REQUEST_ID));
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        String generated = downstreamTraceId.get();
        assertThat(generated).matches("^[a-f0-9]{32}$");
        assertThat(exchange.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo(generated);
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(exchange.getResponse().getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(exchange.getResponse().getHeaders().getFirst("Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
    }

    @Test
    void rejectsRequestsExceedingWindowLimitAndExemptsActuatorHealth() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-30T10:00:15Z"), ZoneOffset.UTC);
        var rateLimitFilter = new GatewayRateLimitGlobalFilter(true, 2, 10, 20, fixedClock);
        GatewayFilterChain okChain = ex -> Mono.empty();

        for (int i = 0; i < 2; i++) {
            var exchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post("/api/auth/login")
                            .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                            .build());
            rateLimitFilter.filter(exchange, okChain).block();
            assertThat(exchange.getResponse().getStatusCode()).isNull();
        }

        var blocked = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/auth/login")
                        .header(TraceHeaders.REQUEST_ID, "client-trace-429")
                        .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                        .build());
        rateLimitFilter.filter(blocked, okChain).block();

        assertThat(blocked.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(blocked.getResponse().getHeaders().getFirst("Retry-After")).isEqualTo("45");
        assertThat(blocked.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo("client-trace-429");
        String body = blocked.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body).contains(ErrorCodes.RATE_LIMITED).contains("client-trace-429");

        // /actuator 探针即使同 IP 超限后依然豁免
        var actuator = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/health")
                        .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                        .build());
        rateLimitFilter.filter(actuator, okChain).block();
        assertThat(actuator.getResponse().getStatusCode()).isNull();
    }
}
