package edu.wfust.learning.gateway;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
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

    @Test
    void enforcesTtsAuthenticationWithSameJwtContractAndAllowsPublicOrNonTtsRoutes() {
        String secret = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        var key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        var filter = new TtsJwtAuthGlobalFilter(secret);
        var failClosedFilter = new TtsJwtAuthGlobalFilter("");

        // 非 /api/tts 路由即使无 Token 也不由此过滤器拦截
        var coursesPassed = new AtomicBoolean(false);
        var coursesExchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        filter.filter(coursesExchange, ex -> {
            coursesPassed.set(true);
            return Mono.empty();
        }).block();
        assertThat(coursesPassed.get()).isTrue();

        // 未配置 JWT 密钥时 fail-closed 拒绝 TTS 请求
        var unconfiguredExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize").build());
        failClosedFilter.filter(unconfiguredExchange, ex -> Mono.empty()).block();
        assertThat(unconfiguredExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 缺失 Authorization 头返回 401 JSON 并回写 TraceId
        var missingToken = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize")
                        .header(TraceHeaders.REQUEST_ID, "tts-trace-401")
                        .build());
        filter.filter(missingToken, ex -> Mono.empty()).block();
        assertThat(missingToken.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(missingToken.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo("tts-trace-401");
        String body = missingToken.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body).contains("UNAUTHORIZED").contains("请先登录后使用语音播报");

        // 篡改或过期 Token 返回 401
        String expiredToken = Jwts.builder()
                .subject("student-1")
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key)
                .compact();
        var expiredExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken)
                        .build());
        filter.filter(expiredExchange, ex -> Mono.empty()).block();
        assertThat(expiredExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        var tamperedExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token")
                        .build());
        filter.filter(tamperedExchange, ex -> Mono.empty()).block();
        assertThat(tamperedExchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 有效 JWT 放行
        String validToken = Jwts.builder()
                .subject("student-1")
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(key)
                .compact();
        var allowed = new AtomicBoolean(false);
        var validExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .build());
        filter.filter(validExchange, ex -> {
            allowed.set(true);
            return Mono.empty();
        }).block();
        assertThat(allowed.get()).isTrue();
        assertThat(validExchange.getResponse().getStatusCode()).isNull();

        // /api/files/parse 同样执行 fail-closed JWT 鉴权
        var missingFilesToken = MockServerWebExchange.from(MockServerHttpRequest.post("/api/files/parse").build());
        filter.filter(missingFilesToken, ex -> Mono.empty()).block();
        assertThat(missingFilesToken.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        var filesAllowed = new AtomicBoolean(false);
        var validFilesExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/files/parse")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .build());
        filter.filter(validFilesExchange, ex -> {
            filesAllowed.set(true);
            return Mono.empty();
        }).block();
        assertThat(filesAllowed.get()).isTrue();
    }

    @Test
    void rateLimitsTtsRoutesInDedicatedBucketIndependentFromAiBucket() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-30T10:00:15Z"), ZoneOffset.UTC);
        var rateLimitFilter = new GatewayRateLimitGlobalFilter(true, 2, 1, 20, 3, fixedClock);
        GatewayFilterChain okChain = ex -> Mono.empty();

        // /api/tts 与 /api/ai 使用各自独立的分钟窗口配额
        for (int i = 0; i < 3; i++) {
            var ttsExchange = MockServerWebExchange.from(
                    MockServerHttpRequest.post("/api/tts/synthesize")
                            .remoteAddress(new InetSocketAddress("10.0.0.9", 23456))
                            .build());
            rateLimitFilter.filter(ttsExchange, okChain).block();
            assertThat(ttsExchange.getResponse().getStatusCode()).isNull();
        }

        // 第 1 次 /api/ai 不受 /api/tts 影响
        var aiExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/ask")
                        .remoteAddress(new InetSocketAddress("10.0.0.9", 23456))
                        .build());
        rateLimitFilter.filter(aiExchange, okChain).block();
        assertThat(aiExchange.getResponse().getStatusCode()).isNull();

        // 第 4 次 /api/tts 超出 ttsPerMinute=3 后返回 429
        var blockedTts = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/tts/synthesize")
                        .remoteAddress(new InetSocketAddress("10.0.0.9", 23456))
                        .build());
        rateLimitFilter.filter(blockedTts, okChain).block();
        assertThat(blockedTts.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }
}
