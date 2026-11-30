package edu.wfust.learning.ai;

import edu.wfust.learning.common.TraceHeaders;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 为 AI 服务提取或生成 X-Request-Id 并写入 MDC，在流式及同步请求结束后清理上下文。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = TraceHeaders.sanitizeOrGenerate(request.getHeader(TraceHeaders.REQUEST_ID));
        MDC.put(TraceHeaders.MDC_KEY, traceId);
        response.setHeader(TraceHeaders.REQUEST_ID, traceId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
    }
}
