package edu.wfust.learning.platform.config;

import edu.wfust.learning.common.DeadlineHeaders;
import edu.wfust.learning.common.TraceHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 在请求进入 Spring Security 链之前绑定链路追踪标识（MDC + 响应头），确保日志与异常响应均可追溯。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = TraceHeaders.sanitizeOrGenerate(request.getHeader(TraceHeaders.REQUEST_ID));
        String deadlineHeader = DeadlineHeaders.sanitizeHeader(request.getHeader(DeadlineHeaders.HEADER));
        MDC.put(TraceHeaders.MDC_KEY, traceId);
        if (deadlineHeader != null) {
            MDC.put(DeadlineHeaders.MDC_KEY, deadlineHeader);
        }
        response.setHeader(TraceHeaders.REQUEST_ID, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TraceHeaders.MDC_KEY);
            MDC.remove(DeadlineHeaders.MDC_KEY);
        }
    }

    /**
     * 为跨服务 RestClient 提供统一的 X-Request-Id 透传拦截器。
     */
    public static ClientHttpRequestInterceptor tracePropagationInterceptor() {
        return (request, body, execution) -> {
            if (request.getHeaders().getFirst(TraceHeaders.REQUEST_ID) == null) {
                String traceId = MDC.get(TraceHeaders.MDC_KEY);
                if (traceId != null && !traceId.isBlank()) {
                    request.getHeaders().set(TraceHeaders.REQUEST_ID, traceId);
                }
            }
            if (request.getHeaders().getFirst(DeadlineHeaders.HEADER) == null) {
                String deadline = MDC.get(DeadlineHeaders.MDC_KEY);
                if (deadline != null && !deadline.isBlank()) {
                    request.getHeaders().set(DeadlineHeaders.HEADER, deadline);
                }
            }
            return execution.execute(request, body);
        };
    }

    /**
     * 构造强制使用 HTTP/1.1 的 JdkClientHttpRequestFactory，避免对 FastAPI/uvicorn 等下游发起 h2c 升级引发异常。
     */
    public static org.springframework.http.client.JdkClientHttpRequestFactory http11RequestFactory(
            java.time.Duration connectTimeout, java.time.Duration readTimeout) {
        var httpClient = java.net.http.HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
        var factory = new org.springframework.http.client.JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return factory;
    }
}
