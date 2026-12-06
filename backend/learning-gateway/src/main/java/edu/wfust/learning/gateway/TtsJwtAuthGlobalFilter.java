package edu.wfust.learning.gateway;

import edu.wfust.learning.common.TraceHeaders;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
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

/**
 * 为透传至 python-bridge 的 /api/tts/** 与 /api/files/** 路由补充与 ai-service/learning-service 同源的 JWT 鉴权：
 * 未配置有效密钥（fail-closed）或令牌缺失、篡改、过期时统一返回 401 JSON，驱动前端自动续期。
 */
@Component
public class TtsJwtAuthGlobalFilter implements GlobalFilter, Ordered {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;

    public TtsJwtAuthGlobalFilter(@Value("${security.jwt.secret:}") String secret) {
        if (secret != null && !secret.isBlank()) {
            byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
            this.key = bytes.length >= MIN_SECRET_BYTES ? Keys.hmacShaKeyFor(bytes) : null;
        } else {
            this.key = null;
        }
    }

    private static boolean requiresJwt(String path) {
        if (path == null) {
            return false;
        }
        return "/api/tts".equals(path) || path.startsWith("/api/tts/")
                || "/api/files".equals(path) || path.startsWith("/api/files/");
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        if (!requiresJwt(path)) {
            return chain.filter(exchange);
        }

        if (key == null) {
            return unauthorized(exchange);
        }

        String header = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return unauthorized(exchange);
        }

        String token = header.substring(BEARER_PREFIX.length()).trim();
        if (token.isEmpty()) {
            return unauthorized(exchange);
        }

        try {
            Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank()) {
                return unauthorized(exchange);
            }
        } catch (RuntimeException ignored) {
            return unauthorized(exchange);
        }

        return chain.filter(exchange);
    }

    private static Mono<Void> unauthorized(ServerWebExchange exchange) {
        String traceId = resolveTraceId(exchange);
        String path = exchange.getRequest().getURI().getPath();
        String message = path != null && path.startsWith("/api/files")
                ? "请先登录后上传解析文件"
                : "请先登录后使用语音播报";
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
