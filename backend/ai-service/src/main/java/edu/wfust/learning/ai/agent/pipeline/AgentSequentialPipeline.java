package edu.wfust.learning.ai.agent.pipeline;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.common.TraceHeaders;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 基于 AgentScope 2.0.5 状态检查点模型的轻量阶段顺序编排器（AgentSequentialPipeline）：
 * 按确定性 Stage 序列依次推进，显式维护 MDC traceId 与超时边界，并回调检查点状态。
 */
@Component
public class AgentSequentialPipeline {

    @FunctionalInterface
    public interface StageAction<C> {
        void execute(C context) throws Exception;
    }

    public record StageDefinition<C>(
            String stageName,
            String runningMessage,
            int progressPercent,
            StageAction<C> action
    ) { }

    public <C> void execute(
            C context,
            List<StageDefinition<C>> stages,
            Duration perStageTimeout,
            ExecutorService executor,
            String traceId,
            Consumer<StageDefinition<C>> onStageStart
    ) {
        Duration timeout = perStageTimeout == null ? Duration.ofSeconds(90) : perStageTimeout;
        for (StageDefinition<C> stage : stages) {
            if (onStageStart != null) {
                onStageStart.accept(stage);
            }
            CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
                String prevTrace = MDC.get(TraceHeaders.MDC_KEY);
                applyTraceMdc(traceId);
                try {
                    stage.action().execute(context);
                } catch (RuntimeException re) {
                    throw re;
                } catch (Exception ex) {
                    throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, "PPT_PIPELINE_STAGE_FAILED",
                            "流水线阶段 " + stage.stageName() + " 执行失败: " + ex.getMessage(), true, ex);
                } finally {
                    restoreTraceMdc(prevTrace);
                }
            }, executor);

            try {
                future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException timeoutEx) {
                future.cancel(true);
                throw new AiFailure(HttpStatus.GATEWAY_TIMEOUT, "PPT_PIPELINE_STAGE_TIMEOUT",
                        "流水线阶段 " + stage.stageName() + " 处理超时，请适当精简课件页数后重试。", true, timeoutEx);
            } catch (InterruptedException interrupted) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "PPT_PIPELINE_INTERRUPTED",
                        "流水线处理被中断。", true, interrupted);
            } catch (ExecutionException execEx) {
                Throwable cause = execEx.getCause();
                if (cause instanceof AiFailure aiFailure) {
                    throw aiFailure;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new AiFailure(HttpStatus.INTERNAL_SERVER_ERROR, "PPT_PIPELINE_STAGE_FAILED",
                        "流水线阶段 " + stage.stageName() + " 执行失败。", true, cause);
            }
        }
    }

    private static void applyTraceMdc(String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId.trim());
        } else {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
    }

    private static void restoreTraceMdc(String previous) {
        if (previous != null && !previous.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, previous);
        } else {
            MDC.remove(TraceHeaders.MDC_KEY);
        }
    }
}
