package edu.wfust.learning.gateway;

import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.common.DeadlineHeaders;
import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ReactiveValueOperations;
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
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
    void stripsForgedDeadlineHeaderAndIssuesAuthoritativeBudgetPerRoute() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-30T13:00:00Z"), ZoneOffset.UTC);
        var filter = new TraceAndSecurityGlobalFilter(fixedClock);
        AtomicReference<String> aiDeadline = new AtomicReference<>();
        AtomicReference<String> apiDeadline = new AtomicReference<>();

        var aiExchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/ask/stream")
                        .header(DeadlineHeaders.HEADER, "99999999999999")
                        .build());
        filter.filter(aiExchange, ex -> {
            aiDeadline.set(ex.getRequest().getHeaders().getFirst(DeadlineHeaders.HEADER));
            return Mono.empty();
        }).block();

        var apiExchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/courses")
                        .header(DeadlineHeaders.HEADER, "1")
                        .build());
        filter.filter(apiExchange, ex -> {
            apiDeadline.set(ex.getRequest().getHeaders().getFirst(DeadlineHeaders.HEADER));
            return Mono.empty();
        }).block();

        assertThat(Long.parseLong(aiDeadline.get())).isEqualTo(fixedClock.millis() + 180_000L);
        assertThat(Long.parseLong(apiDeadline.get())).isEqualTo(fixedClock.millis() + 30_000L);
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
    void bucketsAuthenticatedUsersIndependentlyOnSameIpAndExemptsReadonlyConfigListsFromAiBucket() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-30T10:00:15Z"), ZoneOffset.UTC);
        var rateLimitFilter = new GatewayRateLimitGlobalFilter(true, 10, 1, 10, fixedClock);
        GatewayFilterChain okChain = ex -> Mono.empty();

        var u1First = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/ask")
                        .remoteAddress(new InetSocketAddress("10.0.0.8", 12345)).build());
        u1First.getAttributes().put("slp.auth.userId", "101");
        rateLimitFilter.filter(u1First, okChain).block();
        assertThat(u1First.getResponse().getStatusCode()).isNull();

        var u2First = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/ask")
                        .remoteAddress(new InetSocketAddress("10.0.0.8", 12345)).build());
        u2First.getAttributes().put("slp.auth.userId", "202");
        rateLimitFilter.filter(u2First, okChain).block();
        assertThat(u2First.getResponse().getStatusCode()).isNull();

        var u1Second = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/ask")
                        .remoteAddress(new InetSocketAddress("10.0.0.8", 12345)).build());
        u1Second.getAttributes().put("slp.auth.userId", "101");
        rateLimitFilter.filter(u1Second, okChain).block();
        assertThat(u1Second.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // 零成本只读列表走 API 桶（limit=10），即使 u1 的 AI 桶已满依然放行
        var readonlyList = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/ai/code-clinic/cases")
                        .remoteAddress(new InetSocketAddress("10.0.0.8", 12345)).build());
        readonlyList.getAttributes().put("slp.auth.userId", "101");
        rateLimitFilter.filter(readonlyList, okChain).block();
        assertThat(readonlyList.getResponse().getStatusCode()).isNull();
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

    @Test
    void stripsExternalInternalTokenIgnoresSpoofedXffAndEvictsBucketsWithoutClearingActiveLimit() {
        var traceFilter = new TraceAndSecurityGlobalFilter();
        var spoofedInternal = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/compare")
                        .header(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER, "forged-secret")
                        .build());
        AtomicReference<String> forwardedInternalHeader = new AtomicReference<>("untouched");
        traceFilter.filter(spoofedInternal, ex -> {
            forwardedInternalHeader.set(ex.getRequest().getHeaders().getFirst(AuthRevocationKeys.INTERNAL_SERVICE_TOKEN_HEADER));
            return Mono.empty();
        }).block();
        assertThat(forwardedInternalHeader.get()).isNull();

        // 同时剥离外部伪造的 X-Internal-Token
        var spoofedBridgeHeader = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/ai/compare")
                        .header("X-Internal-Token", "forged-bridge-secret")
                        .build());
        AtomicReference<String> forwardedBridgeHeader = new AtomicReference<>("untouched");
        traceFilter.filter(spoofedBridgeHeader, ex -> {
            forwardedBridgeHeader.set(ex.getRequest().getHeaders().getFirst("X-Internal-Token"));
            return Mono.empty();
        }).block();
        assertThat(forwardedBridgeHeader.get()).isNull();

        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-30T10:00:15Z"), ZoneOffset.UTC);
        var defaultFilter = new GatewayRateLimitGlobalFilter(true, 2, 10, 20, 10, fixedClock);
        GatewayFilterChain okChain = ex -> Mono.empty();

        // 1) 未配置 trusted-proxies 时伪造不同 X-Forwarded-For 仍按真实 remoteAddress 限流
        for (int i = 0; i < 2; i++) {
            var ex = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/refresh")
                    .header("X-Forwarded-For", "1.1.1." + i)
                    .remoteAddress(new InetSocketAddress("10.1.1.9", 1000))
                    .build());
            defaultFilter.filter(ex, okChain).block();
            assertThat(ex.getResponse().getStatusCode()).isNull();
        }
        var blockedRefresh = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/refresh")
                .header("X-Forwarded-For", "9.9.9.9")
                .remoteAddress(new InetSocketAddress("10.1.1.9", 1000))
                .build());
        defaultFilter.filter(blockedRefresh, okChain).block();
        assertThat(blockedRefresh.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // /api/auth/logout 归入 AUTH 限流组，且允许携带过期 Bearer 透传至下游撤销 refreshToken
        var blockedLogout = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/logout")
                .remoteAddress(new InetSocketAddress("10.1.1.9", 1000))
                .build());
        defaultFilter.filter(blockedLogout, okChain).block();
        assertThat(blockedLogout.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        var jwtFilter = new TtsJwtAuthGlobalFilter("0123456789abcdef0123456789abcdef", (GatewayTokenRevocationChecker) null);
        AtomicBoolean logoutForwarded = new AtomicBoolean(false);
        var logoutExchange = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/logout")
                .header(HttpHeaders.AUTHORIZATION, "Bearer expired.or.revoked.jwt")
                .build());
        jwtFilter.filter(logoutExchange, ex -> {
            logoutForwarded.set(true);
            return Mono.empty();
        }).block();
        assertThat(logoutForwarded.get()).isTrue();

        // 2) 超过 4096 桶上限时按低频/过期淘汰至 75%，绝不清空高计数活跃限流桶
        for (int i = 0; i < 4150; i++) {
            int b3 = i / 250;
            int b4 = (i % 250) + 1;
            var fill = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login")
                    .remoteAddress(new InetSocketAddress("192.168." + b3 + "." + b4, 2000))
                    .build());
            defaultFilter.filter(fill, okChain).block();
        }
        assertThat(defaultFilter.trackedBucketCount()).isLessThanOrEqualTo(4096);
        var stillBlocked = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login")
                .remoteAddress(new InetSocketAddress("10.1.1.9", 1000))
                .build());
        defaultFilter.filter(stillBlocked, okChain).block();
        assertThat(stillBlocked.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        // 3) 配置可信代理网段时从 X-Forwarded-For 自右向左取真实客户 IP
        var trustedFilter = new GatewayRateLimitGlobalFilter(true, 1, 10, 20, 10, fixedClock, "172.18.0.0/16");
        var clientA = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login")
                .header("X-Forwarded-For", "8.8.8.8, 203.0.113.5, 172.18.0.2")
                .remoteAddress(new InetSocketAddress("172.18.0.10", 8080))
                .build());
        trustedFilter.filter(clientA, okChain).block();
        assertThat(clientA.getResponse().getStatusCode()).isNull();

        var clientAAgain = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login")
                .header("X-Forwarded-For", "4.4.4.4, 203.0.113.5")
                .remoteAddress(new InetSocketAddress("172.18.0.10", 8080))
                .build());
        trustedFilter.filter(clientAAgain, okChain).block();
        assertThat(clientAAgain.getResponse().getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    @SuppressWarnings("unchecked")
    void blocksRevokedDisabledAndFailClosedTokensAtGatewayAcrossApiRoutes() {
        String secret = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        var key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        ReactiveStringRedisTemplate redis = mock(ReactiveStringRedisTemplate.class);
        ReactiveValueOperations<String, String> ops = mock(ReactiveValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);

        var checker = new GatewayTokenRevocationChecker(redis, true);
        var filter = new TtsJwtAuthGlobalFilter(secret, checker);

        String validJwt = Jwts.builder()
                .subject("15")
                .claim("role", "STUDENT")
                .claim("iatMs", 2_000L)
                .issuedAt(new Date(2_000L))
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(key)
                .compact();

        String blacklistKey = AuthRevocationKeys.authBlacklist(AuthRevocationKeys.sha256Hex(validJwt));
        String disabledKey = AuthRevocationKeys.authUserDisabled(15L);
        String revokedBeforeKey = AuthRevocationKeys.authRevokedBefore(15L);

        // 0) 所有吊销键不存在（Redis Mono.empty()）时合法放行
        when(ops.get(blacklistKey)).thenReturn(Mono.empty());
        when(ops.get(disabledKey)).thenReturn(Mono.empty());
        when(ops.get(revokedBeforeKey)).thenReturn(Mono.empty());
        var allowed = new AtomicBoolean(false);
        var cleanExchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/system/status")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .build());
        filter.filter(cleanExchange, ex -> {
            allowed.set(true);
            return Mono.empty();
        }).block();
        assertThat(allowed.get()).isTrue();
        assertThat(cleanExchange.getResponse().getStatusCode()).isNull();

        // 1) 黑名单命中的令牌访问普通 /api/courses 也被网关立即拦截为 401
        when(ops.get(blacklistKey)).thenReturn(Mono.just("1"));
        var blacklisted = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .build());
        filter.filter(blacklisted, ex -> Mono.empty()).block();
        assertThat(blacklisted.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 2) 禁用标记拦截
        when(ops.get(blacklistKey)).thenReturn(Mono.empty());
        when(ops.get(disabledKey)).thenReturn(Mono.just("1"));
        var disabled = MockServerWebExchange.from(MockServerHttpRequest.post("/api/ai/ask")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .build());
        filter.filter(disabled, ex -> Mono.empty()).block();
        assertThat(disabled.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 3) revokedBefore 拦截（iatMs 2000 < 2500）
        when(ops.get(disabledKey)).thenReturn(Mono.empty());
        when(ops.get(revokedBeforeKey)).thenReturn(Mono.just("2500"));
        var revokedBefore = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .build());
        filter.filter(revokedBefore, ex -> Mono.empty()).block();
        assertThat(revokedBefore.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 4) Redis 异常时 Fail-Closed 拦截
        when(ops.get(anyString())).thenReturn(Mono.error(new IllegalStateException("redis timeout")));
        var redisError = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + validJwt)
                .build());
        filter.filter(redisError, ex -> Mono.empty()).block();
        assertThat(redisError.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 5) 公开登录端点即使携带过期/黑名单旧令牌也允许到达认证服务重新登录
        var loginAllowed = new AtomicBoolean(false);
        var loginEx = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login")
                .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.old.jwt")
                .build());
        filter.filter(loginEx, ex -> {
            loginAllowed.set(true);
            return Mono.empty();
        }).block();
        assertThat(loginAllowed.get()).isTrue();

        // 严禁调用 MGET / EXISTS（兼容生产 Redis 最小权限 ACL）
        verify(ops, never()).multiGet(anyCollection());
        verify(redis, never()).hasKey(anyString());
    }

    @Test
    void gatewayErrorWebExceptionHandlerReturnsSanitizedJsonAndTraceIdFor404_503_504_500() {
        var handler = new GatewayErrorWebExceptionHandler();

        var notFound = MockServerWebExchange.from(MockServerHttpRequest.get("/api/unknown")
                .header(TraceHeaders.REQUEST_ID, "trace-gw-404")
                .build());
        handler.handle(notFound, new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND, "No static resource"))
                .block();
        assertThat(notFound.getResponse().getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo("trace-gw-404");
        String body404 = notFound.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body404).contains(ErrorCodes.REQUEST_REJECTED).contains("trace-gw-404").doesNotContain("No static resource");

        var unavailable = MockServerWebExchange.from(MockServerHttpRequest.get("/api/courses").build());
        unavailable.getAttributes().put(TraceAndSecurityGlobalFilter.ATTR_TRACE_ID, "trace-gw-503");
        handler.handle(unavailable, new java.net.ConnectException("Connection refused: 127.0.0.1:8081")).block();
        assertThat(unavailable.getResponse().getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(unavailable.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo("trace-gw-503");
        String body503 = unavailable.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body503).contains("SERVICE_UNAVAILABLE").contains("trace-gw-503").doesNotContain("127.0.0.1:8081");

        var timedOut = MockServerWebExchange.from(MockServerHttpRequest.post("/api/ai/ask")
                .header(TraceHeaders.REQUEST_ID, "trace-gw-504")
                .build());
        handler.handle(timedOut, new java.util.concurrent.TimeoutException("read timed out")).block();
        assertThat(timedOut.getResponse().getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(timedOut.getResponse().getHeaders().getFirst(TraceHeaders.REQUEST_ID)).isEqualTo("trace-gw-504");
        String body504 = timedOut.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body504).contains("GATEWAY_TIMEOUT").contains("trace-gw-504");

        var unexpected = MockServerWebExchange.from(MockServerHttpRequest.get("/api/dashboard")
                .header(TraceHeaders.REQUEST_ID, "trace-gw-500")
                .build());
        handler.handle(unexpected, new RuntimeException("mysql-secret-host:3306 failed")).block();
        assertThat(unexpected.getResponse().getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        String body500 = unexpected.getResponse().getBodyAsString().block(java.time.Duration.ofSeconds(1));
        assertThat(body500).contains(ErrorCodes.INTERNAL_ERROR).contains("trace-gw-500").doesNotContain("mysql-secret-host");
    }
}
