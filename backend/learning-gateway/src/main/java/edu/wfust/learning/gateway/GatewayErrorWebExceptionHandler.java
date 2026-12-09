package edu.wfust.learning.gateway;

import edu.wfust.learning.common.ErrorCodes;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webflux.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeoutException;

/**
 * 网关统一异常处理器：捕获未由业务服务处理的路由/连接/超时异常，
 * 脱敏后输出包含 X-Request-Id 与 traceId 的标准化 JSON 错误响应。
 */
@Component
@Order(-2)
public class GatewayErrorWebExceptionHandler implements ErrorWebExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(GatewayErrorWebExceptionHandler.class);

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        ServerHttpResponse response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.error(ex);
        }

        String traceId = resolveTraceId(exchange);
        MappedError mapped = mapException(ex);

        log.warn("Gateway error handled traceId={} path={} status={} code={}",
                traceId,
                exchange.getRequest().getURI().getPath(),
                mapped.status().value(),
                mapped.code(),
                ex);

        response.setStatusCode(mapped.status());
        response.getHeaders().setContentType(new MediaType(MediaType.APPLICATION_JSON, StandardCharsets.UTF_8));
        response.getHeaders().set(TraceHeaders.REQUEST_ID, traceId);

        String body = "{\"code\":\"" + escapeJson(mapped.code())
                + "\",\"message\":\"" + escapeJson(mapped.message())
                + "\",\"traceId\":\"" + escapeJson(traceId) + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private static MappedError mapException(Throwable ex) {
        if (ex instanceof ResponseStatusException rse) {
            HttpStatusCode status = rse.getStatusCode();
            int code = status.value();
            return switch (code) {
                case 400 -> new MappedError(status, ErrorCodes.INVALID_INPUT, "请求参数格式不正确");
                case 401 -> new MappedError(status, ErrorCodes.UNAUTHORIZED, "登录状态无效或已过期，请重新登录");
                case 403 -> new MappedError(status, ErrorCodes.FORBIDDEN, "当前账号没有执行此操作的权限");
                case 404 -> new MappedError(status, ErrorCodes.REQUEST_REJECTED, "请求的接口或资源不存在");
                case 405 -> new MappedError(status, ErrorCodes.METHOD_NOT_ALLOWED, "当前接口不支持该请求方法");
                case 429 -> new MappedError(status, ErrorCodes.RATE_LIMITED, "请求过于频繁，请稍后重试");
                case 504 -> new MappedError(status, "GATEWAY_TIMEOUT", "网关等待上游服务响应超时，请稍后重试");
                case 502, 503 -> new MappedError(status, "SERVICE_UNAVAILABLE", "下游服务暂不可用，请稍后重试");
                default -> status.is4xxClientError()
                        ? new MappedError(status, ErrorCodes.REQUEST_REJECTED, "请求未能完成")
                        : new MappedError(status, ErrorCodes.INTERNAL_ERROR, "网关转发请求失败，请稍后重试");
            };
        }
        if (hasCause(ex, TimeoutException.class) || isNettyTimeout(ex)) {
            return new MappedError(HttpStatus.GATEWAY_TIMEOUT, "GATEWAY_TIMEOUT", "网关等待上游服务响应超时，请稍后重试");
        }
        if (hasCause(ex, ConnectException.class) || hasCause(ex, IOException.class)) {
            return new MappedError(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE", "下游服务暂不可用，请稍后重试");
        }
        return new MappedError(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCodes.INTERNAL_ERROR, "服务暂时无法完成请求，请稍后重试");
    }

    private static boolean isNettyTimeout(Throwable ex) {
        Throwable cursor = ex;
        for (int depth = 0; cursor != null && depth < 12; depth++, cursor = cursor.getCause()) {
            String name = cursor.getClass().getName();
            if (name.endsWith("TimeoutException")) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> target) {
        Throwable cursor = ex;
        for (int depth = 0; cursor != null && depth < 12; depth++, cursor = cursor.getCause()) {
            if (target.isInstance(cursor)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveTraceId(ServerWebExchange exchange) {
        Object attr = exchange.getAttribute(TraceAndSecurityGlobalFilter.ATTR_TRACE_ID);
        if (attr instanceof String value && !value.isBlank()) {
            return TraceHeaders.sanitizeOrGenerate(value);
        }
        return TraceHeaders.sanitizeOrGenerate(exchange.getRequest().getHeaders().getFirst(TraceHeaders.REQUEST_ID));
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record MappedError(HttpStatusCode status, String code, String message) {
    }
}
