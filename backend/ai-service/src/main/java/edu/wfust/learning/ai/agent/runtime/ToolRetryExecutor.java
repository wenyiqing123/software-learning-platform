package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * 工具三分法错误分类器与幂等只读工具退避重试执行器：
 * <ul>
 *     <li>{@link ToolErrorCategory#TRANSIENT} 且命中只读幂等白名单：执行有限次数指数退避 + 抖动重试；</li>
 *     <li>{@link ToolErrorCategory#VALIDATION}：绝不重试，记录错误并立即透出参数纠偏提示；</li>
 *     <li>{@link ToolErrorCategory#PERMISSION_OR_FATAL}：绝不重试，计入连续故障熔断计数并立即阻断；</li>
 *     <li>写工具 / HITL 提案工具严格 0 重试；{@link KnowledgeServiceUnavailableException} 0 重试原样透出以维持 503 契约。</li>
 * </ul>
 */
public class ToolRetryExecutor {
    private static final Logger log = LoggerFactory.getLogger(ToolRetryExecutor.class);

    public static final Set<String> IDEMPOTENT_READ_ONLY_TOOLS = Set.of(
            "get_student_mastery_map",
            "get_cognitive_learning_pathway",
            "get_wrong_book_summary",
            "get_due_spaced_reviews",
            "get_today_study_plan",
            "get_learning_recommendations",
            "retrieve_course_knowledge_graph",
            "get_prerequisite_path",
            "get_published_micro_lesson",
            "workspace_read_file",
            "workspace_list_files",
            ContextOffloadTools.TOOL_READ_OFFLOADED
    );

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final int maxRetryAttempts;
    private final long baseBackoffMs;
    private final int circuitBreakerThreshold;
    private final Sleeper sleeper;
    private final Random random;
    private final AgentObservabilityStore observabilityStore;

    public ToolRetryExecutor(AgentScopeProperties properties, AgentObservabilityStore observabilityStore) {
        this(
                properties == null ? 2 : properties.getRuntime().getToolRetryMaxAttempts(),
                properties == null ? 150L : properties.getRuntime().getToolRetryBaseBackoffMs(),
                properties == null ? 3 : properties.getRuntime().getCircuitBreakerThreshold(),
                Thread::sleep,
                ThreadLocalRandom.current(),
                observabilityStore
        );
    }

    public ToolRetryExecutor(
            int maxRetryAttempts,
            long baseBackoffMs,
            int circuitBreakerThreshold,
            Sleeper sleeper,
            Random random,
            AgentObservabilityStore observabilityStore
    ) {
        this.maxRetryAttempts = Math.max(0, Math.min(3, maxRetryAttempts));
        this.baseBackoffMs = Math.max(0L, baseBackoffMs);
        this.circuitBreakerThreshold = Math.max(2, circuitBreakerThreshold);
        this.sleeper = sleeper == null ? Thread::sleep : sleeper;
        this.random = random == null ? ThreadLocalRandom.current() : random;
        this.observabilityStore = observabilityStore;
    }

    /**
     * 在开启 {@code toolGuardEnabled} 时执行带三分法分类与有限重试的受管调用；
     * 若未开启（例如旧版直接单测），直接执行动作以 100% 保留原有行为。
     */
    public <T> T execute(String toolName, StudentRequestContext ctx, Supplier<T> action) {
        if (ctx != null && !ctx.isToolGuardEnabled()) {
            return action.get();
        }
        return executeGuarded(toolName, ctx, action);
    }

    /**
     * 面向 {@code @Tool} 字符串工具的安全包装器：捕获 {@link ClassifiedToolException} 并转换为
     * 清晰的纠偏提示返回给模型（保留 {@link KnowledgeServiceUnavailableException} 0 重试透出保 503）。
     */
    public String executeForToolString(String toolName, StudentRequestContext ctx, Supplier<String> action) {
        try {
            return execute(toolName, ctx, action);
        } catch (ClassifiedToolException cte) {
            return cte.guidanceMessage();
        }
    }

    public <T> T executeGuarded(String toolName, StudentRequestContext ctx, Supplier<T> action) {
        if (ctx != null && ctx.isToolCircuitOpen()) {
            throw new ClassifiedToolException(
                    ToolErrorCategory.PERMISSION_OR_FATAL,
                    503,
                    "TOOL_CIRCUIT_OPEN",
                    "工具熔断已触发，已跳过对「" + safeTool(toolName) + "」的后续调用。",
                    null
            );
        }
        boolean allowRetry = isIdempotentReadOnlyTool(toolName) && maxRetryAttempts > 0;
        int allowedRetries = allowRetry ? maxRetryAttempts : 0;
        int attempt = 0;

        while (true) {
            try {
                T result = action.get();
                if (attempt > 0 && observabilityStore != null) {
                    observabilityStore.recordToolRetrySuccess();
                }
                if (ctx != null) {
                    ctx.resetConsecutiveToolFailures();
                }
                return result;
            } catch (KnowledgeServiceUnavailableException unavailable) {
                // 保持既有 503 KNOWLEDGE_UNAVAILABLE 快速诚实透出语义（0 重试）
                throw unavailable;
            } catch (RuntimeException ex) {
                ClassifiedToolException classified = classifyException(ex);
                if (attempt == 0) {
                    recordClassifiedMetric(classified.category());
                }

                boolean canRetry = classified.category() == ToolErrorCategory.TRANSIENT
                        && attempt < allowedRetries
                        && hasEnoughRemainingBudget(ctx, attempt);
                if (canRetry) {
                    attempt++;
                    if (observabilityStore != null) {
                        observabilityStore.recordToolRetryAttempt();
                    }
                    long backoffMs = computeBackoffMs(attempt);
                    log.debug("Transient error on read-only tool {}, retry {}/{} after {}ms: {}",
                            safeTool(toolName), attempt, allowedRetries, backoffMs, classified.getMessage());
                    if (backoffMs > 0L) {
                        try {
                            sleeper.sleep(backoffMs);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw new ClassifiedToolException(
                                    ToolErrorCategory.PERMISSION_OR_FATAL,
                                    499,
                                    "INTERRUPTED",
                                    "工具重试被中断，当前循环已暂停。",
                                    ie
                            );
                        }
                    }
                    continue;
                }

                if (classified.category() != ToolErrorCategory.VALIDATION && ctx != null) {
                    ctx.recordToolFailureAndCheckCircuit(circuitBreakerThreshold, toolName);
                }
                throw classified;
            }
        }
    }

    public static boolean isIdempotentReadOnlyTool(String toolName) {
        return toolName != null && IDEMPOTENT_READ_ONLY_TOOLS.contains(toolName.trim());
    }

    public static ClassifiedToolException classifyException(Throwable ex) {
        if (ex instanceof ClassifiedToolException cte) {
            return cte;
        }
        if (ex instanceof HttpClientErrorException http4xx) {
            int code = http4xx.getStatusCode().value();
            if (code == 401 || code == 403) {
                return new ClassifiedToolException(
                        ToolErrorCategory.PERMISSION_OR_FATAL,
                        code,
                        "HTTP_" + code,
                        "学情或接口鉴权校验未通过（HTTP " + code + "），已立即终止该工具重试。",
                        ex
                );
            }
            if (code == 408 || code == 429) {
                return new ClassifiedToolException(
                        ToolErrorCategory.TRANSIENT,
                        code,
                        "HTTP_" + code,
                        "下游接口繁忙或瞬时限流（HTTP " + code + "），允许退避重试。",
                        ex
                );
            }
            return new ClassifiedToolException(
                    ToolErrorCategory.VALIDATION,
                    code,
                    "HTTP_" + code,
                    "参数或资源标识未匹配（HTTP " + code + "），请核实真实 ID 或参数格式后重试，不要重复相同错误调用。",
                    ex
            );
        }
        if (ex instanceof HttpServerErrorException http5xx) {
            return new ClassifiedToolException(
                    ToolErrorCategory.TRANSIENT,
                    http5xx.getStatusCode().value(),
                    "HTTP_" + http5xx.getStatusCode().value(),
                    "下游服务瞬时不可用（HTTP " + http5xx.getStatusCode().value() + "）。",
                    ex
            );
        }
        if (ex instanceof RestClientResponseException restEx) {
            int code = restEx.getStatusCode().value();
            if (code == 401 || code == 403) {
                return new ClassifiedToolException(
                        ToolErrorCategory.PERMISSION_OR_FATAL,
                        code,
                        "HTTP_" + code,
                        "学情或接口鉴权校验未通过（HTTP " + code + "），已立即终止该工具重试。",
                        ex
                );
            }
            if (code == 408 || code == 429 || code >= 500) {
                return new ClassifiedToolException(
                        ToolErrorCategory.TRANSIENT,
                        code,
                        "HTTP_" + code,
                        "下游接口繁忙或瞬时故障（HTTP " + code + "）。",
                        ex
                );
            }
            return new ClassifiedToolException(
                    ToolErrorCategory.VALIDATION,
                    code,
                    "HTTP_" + code,
                    "参数或资源标识未匹配（HTTP " + code + "），请核实真实 ID 或参数格式后重试。",
                    ex
            );
        }
        if (hasCause(ex, SocketTimeoutException.class)
                || hasCause(ex, ConnectException.class)
                || hasCause(ex, TimeoutException.class)
                || ex instanceof ResourceAccessException
                || hasCause(ex, IOException.class)) {
            return new ClassifiedToolException(
                    ToolErrorCategory.TRANSIENT,
                    503,
                    "TRANSIENT_IO",
                    "下游网络或服务连接瞬时波动。",
                    ex
            );
        }
        if (ex instanceof IllegalArgumentException) {
            return new ClassifiedToolException(
                    ToolErrorCategory.VALIDATION,
                    400,
                    "INVALID_ARGUMENT",
                    "参数校验未通过：" + ex.getMessage(),
                    ex
            );
        }
        return new ClassifiedToolException(
                ToolErrorCategory.PERMISSION_OR_FATAL,
                500,
                "FATAL_TOOL_ERROR",
                "工具执行遇到不可恢复异常：" + (ex == null ? "unknown" : ex.getMessage()),
                ex
        );
    }

    private long computeBackoffMs(int attempt) {
        if (baseBackoffMs <= 0L) {
            return 0L;
        }
        long exp = baseBackoffMs * (1L << Math.max(0, attempt - 1));
        long jitterBound = Math.max(1L, baseBackoffMs / 2);
        long jitter = random.nextLong(jitterBound + 1L);
        return Math.min(2000L, exp + jitter);
    }

    private boolean hasEnoughRemainingBudget(StudentRequestContext ctx, int nextAttempt) {
        if (ctx == null) {
            return true;
        }
        long expectedSleep = computeMaxBackoffWithoutRandom(nextAttempt + 1);
        return ctx.remainingTimeout().toMillis() > expectedSleep + 250L;
    }

    private long computeMaxBackoffWithoutRandom(int attempt) {
        if (baseBackoffMs <= 0L) {
            return 0L;
        }
        return Math.min(2000L, baseBackoffMs * (1L << Math.max(0, attempt - 1)) + Math.max(1L, baseBackoffMs / 2));
    }

    private void recordClassifiedMetric(ToolErrorCategory category) {
        if (observabilityStore == null || category == null) {
            return;
        }
        observabilityStore.recordToolErrorCategory(category);
    }

    private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        Throwable cur = ex;
        int guard = 0;
        while (cur != null && guard++ < 10) {
            if (type.isInstance(cur)) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    private static String safeTool(String toolName) {
        return toolName == null || toolName.isBlank() ? "unknown_tool" : toolName.trim();
    }
}
