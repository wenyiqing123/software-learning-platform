package edu.wfust.learning.gateway;

import edu.wfust.learning.common.AuthRevocationKeys;
import edu.wfust.learning.common.TraceHeaders;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 网关层统一 JWT 签名与跨服务撤销拦截过滤器：
 * 1) 对 /api/tts/** 与 /api/files/** 执行强制 fail-closed JWT 校验；
 * 2) 对其余需鉴权的 /api/** 路由，只要携带 Bearer 令牌即与 Redis 撤销列表联动提前阻断已登出/禁用令牌。
 */
@Component
public class TtsJwtAuthGlobalFilter implements GlobalFilter, Ordered {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MIN_SECRET_BYTES = 32;
    private static final Set<String> PUBLIC_API_PATHS = Set.of(
            "/api/auth/login",
            "/api/auth/register",
            "/api/auth/refresh",
            "/api/auth/logout",
            "/api/ai/matrix-health"
    );

    private final SecretKey key;
    private final GatewayTokenRevocationChecker revocationChecker;

    public TtsJwtAuthGlobalFilter(String secret) {
        this(secret, (GatewayTokenRevocationChecker) null);
    }

    @Autowired
    public TtsJwtAuthGlobalFilter(
            @Value("${security.jwt.secret:}") String secret,
            ObjectProvider<GatewayTokenRevocationChecker> revocationCheckerProvider
    ) {
        this(secret, revocationCheckerProvider == null ? null : revocationCheckerProvider.getIfAvailable());
    }

    TtsJwtAuthGlobalFilter(String secret, GatewayTokenRevocationChecker revocationChecker) {
        if (secret != null && !secret.isBlank()) {
            byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
            this.key = bytes.length >= MIN_SECRET_BYTES ? Keys.hmacShaKeyFor(bytes) : null;
        } else {
            this.key = null;
        }
        this.revocationChecker = revocationChecker;
    }

    private static boolean requiresJwt(String path) {
        if (path == null) {
            return false;
        }
        return "/api/tts".equals(path) || path.startsWith("/api/tts/")
                || "/api/files".equals(path) || path.startsWith("/api/files/");
    }

    private static boolean shouldCheckBearerOnApiRoute(String path) {
        if (path == null || !path.startsWith("/api/") || PUBLIC_API_PATHS.contains(path)) {
            return false;
        }
        return true;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        boolean mandatoryJwt = requiresJwt(path);
        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        boolean hasBearer = header != null && header.startsWith(BEARER_PREFIX);

        if (!mandatoryJwt) {
            if (!hasBearer || revocationChecker == null || !shouldCheckBearerOnApiRoute(path)) {
                return chain.filter(exchange);
            }
        }

        if (key == null || !hasBearer) {
            return unauthorized(exchange);
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            return unauthorized(exchange);
        }

        Claims claims;
        try {
            claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank()) {
                return unauthorized(exchange);
            }
            String role = claims.get("role", String.class);
            if (role != null && !role.isBlank() && !AuthRevocationKeys.isAllowedRole(role)) {
                return unauthorized(exchange);
            }
        } catch (RuntimeException ignored) {
            return unauthorized(exchange);
        }

        if (revocationChecker == null) {
            exchange.getAttributes().put("slp.auth.userId", claims.getSubject().trim());
            return chain.filter(exchange);
        }
        return revocationChecker.isRevoked(token, claims)
                .flatMap(revoked -> {
                    if (Boolean.TRUE.equals(revoked)) {
                        return unauthorized(exchange);
                    }
                    exchange.getAttributes().put("slp.auth.userId", claims.getSubject().trim());
                    return chain.filter(exchange);
                });
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange) {
        String traceId = resolveTraceId(exchange);
        String path = exchange.getRequest().getURI().getPath();
        String message;
        if (path != null && path.startsWith("/api/files")) {
            message = "请先登录后上传解析文件";
        } else if (path != null && path.startsWith("/api/tts")) {
            message = "请先登录后使用语音播报";
        } else {
            message = "登录状态已失效，请重新登录";
        }
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        exchange.getResponse().getHeaders().set(TraceHeaders.REQUEST_ID, traceId);

        String payload = "{\"code\":\"UNAUTHORIZED\",\"message\":\"" + message + "\",\"traceId\":\""
                + escapeJson(traceId) + "\"}";
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(payload.getBytes(StandardCharsets.UTF_8));
        return exchange.getResponse().writeWith(Mono.just(buffer));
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
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }
}
