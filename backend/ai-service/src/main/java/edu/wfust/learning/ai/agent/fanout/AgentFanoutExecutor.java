package edu.wfust.learning.ai.agent.fanout;

import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.InputGuardAndBudgetMiddleware;
import edu.wfust.learning.ai.agent.TraceAndMetricsMiddleware;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher.Permit;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.tool.ToolkitConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 复杂学习请求并行子智能体编排器：
 * - 基于 AgentScope 2.0.5 原生 ToolkitConfig.parallel(true) + Reactor Mono.zip 并行调度
 *   LearnerContextAnalyst 与 GraphEvidenceCoach；
 * - 显式在分支线程池内恢复 MDC traceId 与 StudentRequestContext，并同步输出带 parallelGroupId 的轨迹；
 * - 遇到图谱/Bridge 503（KnowledgeServiceUnavailableException）立即诚实透出，绝不降级假答或误触 V19 转交。
 */
@Component
public class AgentFanoutExecutor implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(AgentFanoutExecutor.class);
    public static final String MODE_PARALLEL_FANOUT = "PARALLEL_FANOUT";

    private final AgentScopeProperties properties;
    private final ExecutorService workers;
    private final Scheduler scheduler;
    private volatile AgentBulkheadDispatcher bulkheadDispatcher;

    public AgentFanoutExecutor(AgentScopeProperties properties) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        int threads = this.properties.getFanout().getMaxParallelThreads();
        AtomicInteger counter = new AtomicInteger(1);
        this.workers = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "as-fanout-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        this.scheduler = Schedulers.fromExecutorService(this.workers, "as-fanout-scheduler");
    }

    @Autowired(required = false)
    public void setBulkheadDispatcher(AgentBulkheadDispatcher bulkheadDispatcher) {
        this.bulkheadDispatcher = bulkheadDispatcher;
    }

    public ToolkitConfig createParallelToolkitConfig() {
        return ToolkitConfig.builder()
                .parallel(properties.getFanout().isParallelToolExecution())
                .executorService(workers)
                .build();
    }

    public record FanoutBranchResult(
            String agentName,
            boolean success,
            boolean degraded,
            String content,
            long durationMs
    ) {
    }

    public record FanoutExecutionResult(
            String parallelGroupId,
            long wallClockMs,
            FanoutBranchResult learnerBranch,
            FanoutBranchResult graphBranch,
            String combinedBrief
    ) {
    }

    public FanoutExecutionResult executeParallel(
            StudentRequestContext reqCtx,
            String question,
            List<PythonTriple> initialTriples,
            Supplier<ReActAgent> learnerAgentSupplier,
            Supplier<ReActAgent> graphAgentSupplier
    ) {
        Duration timeout = reqCtx != null ? reqCtx.remainingTimeout() : properties.getFanout().getBranchTimeout().plusSeconds(5);
        return executeParallelAsync(reqCtx, question, initialTriples, learnerAgentSupplier, graphAgentSupplier)
                .block(timeout);
    }

    public Mono<FanoutExecutionResult> executeParallelAsync(
            StudentRequestContext reqCtx,
            String question,
            List<PythonTriple> initialTriples,
            Supplier<ReActAgent> learnerAgentSupplier,
            Supplier<ReActAgent> graphAgentSupplier
    ) {
        String groupId = "fanout-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String traceId = reqCtx != null ? reqCtx.traceId() : MDC.get(TraceHeaders.MDC_KEY);
        Duration branchTimeout = properties.getFanout().getBranchTimeout();
        long parallelStartNanos = System.nanoTime();

        emitBranchStart(reqCtx, groupId, "LearnerContextAnalyst", "call_learner_context_analyst",
                "并行分派学情诊断专员读取掌握度、错题与学习计划", traceId);
        emitBranchStart(reqCtx, groupId, "GraphEvidenceCoach", "call_graph_evidence_coach",
                "并行分派图谱核查专员检索课程三元组、先修路径与微课", traceId);

        Msg learnerTask = buildLearnerTaskMessage(question);
        Msg graphTask = buildGraphTaskMessage(question, initialTriples);

        Mono<FanoutBranchResult> learnerMono = runLearnerBranch(
                reqCtx, groupId, traceId, branchTimeout, learnerAgentSupplier, learnerTask);
        Mono<FanoutBranchResult> graphMono = runGraphBranch(
                reqCtx, groupId, traceId, branchTimeout, graphAgentSupplier, graphTask);

        return Mono.zip(learnerMono, graphMono)
                .map(tuple -> {
                    long wallClockMs = Math.max(1L, (System.nanoTime() - parallelStartNanos) / 1_000_000L);
                    if (reqCtx != null && reqCtx.knowledgeUnavailable() != null) {
                        throw reqCtx.knowledgeUnavailable();
                    }
                    FanoutBranchResult learnerRes = tuple.getT1();
                    FanoutBranchResult graphRes = tuple.getT2();
                    if (reqCtx != null) {
                        reqCtx.markParallelFanout(wallClockMs);
                    }
                    emitBranchDone(reqCtx, groupId, wallClockMs, learnerRes, "call_learner_context_analyst", traceId);
                    emitBranchDone(reqCtx, groupId, wallClockMs, graphRes, "call_graph_evidence_coach", traceId);
                    String combined = formatCombinedBrief(learnerRes, graphRes, wallClockMs);
                    return new FanoutExecutionResult(groupId, wallClockMs, learnerRes, graphRes, combined);
                });
    }

    private Mono<FanoutBranchResult> runLearnerBranch(
            StudentRequestContext reqCtx,
            String groupId,
            String traceId,
            Duration branchTimeout,
            Supplier<ReActAgent> agentSupplier,
            Msg taskMsg
    ) {
        return Mono.defer(() -> {
                    long startNanos = System.nanoTime();
                    String prevTrace = MDC.get(TraceHeaders.MDC_KEY);
                    applyTraceMdc(traceId);
                    Permit permit = bulkheadDispatcher != null ? bulkheadDispatcher.acquire(BulkheadDomain.TOOL_FANOUT) : null;
                    RuntimeContext rc = buildBranchContext(reqCtx, groupId);
                    return agentSupplier.get()
                            .call(List.of(taskMsg), rc)
                            .timeout(branchTimeout)
                            .map(msg -> {
                                String text = msg == null ? "" : msg.getTextContent();
                                long dur = elapsedMs(startNanos);
                                boolean ok = text != null && !text.isBlank();
                                return new FanoutBranchResult(
                                        "LearnerContextAnalyst", ok, !ok,
                                        ok ? text.trim() : "学情专员暂未返回补充摘要。", dur);
                            })
                            .onErrorResume(err -> {
                                long dur = elapsedMs(startNanos);
                                log.debug("Parallel learner branch degraded cleanly ({}ms): {}", dur, err.getMessage());
                                return Mono.just(new FanoutBranchResult(
                                        "LearnerContextAnalyst", false, true,
                                        "个人学情画像读取超时或暂不可用，先依据课程图谱与通用规范分析。", dur));
                            })
                            .doFinally(sig -> {
                                if (permit != null) {
                                    permit.release();
                                }
                                restoreTraceMdc(prevTrace);
                            });
                })
                .subscribeOn(scheduler);
    }

    private Mono<FanoutBranchResult> runGraphBranch(
            StudentRequestContext reqCtx,
            String groupId,
            String traceId,
            Duration branchTimeout,
            Supplier<ReActAgent> agentSupplier,
            Msg taskMsg
    ) {
        return Mono.defer(() -> {
                    long startNanos = System.nanoTime();
                    String prevTrace = MDC.get(TraceHeaders.MDC_KEY);
                    applyTraceMdc(traceId);
                    Permit permit = bulkheadDispatcher != null ? bulkheadDispatcher.acquire(BulkheadDomain.TOOL_FANOUT) : null;
                    RuntimeContext rc = buildBranchContext(reqCtx, groupId);
                    return agentSupplier.get()
                            .call(List.of(taskMsg), rc)
                            .timeout(branchTimeout)
                            .map(msg -> {
                                if (reqCtx != null && reqCtx.knowledgeUnavailable() != null) {
                                    throw reqCtx.knowledgeUnavailable();
                                }
                                String text = msg == null ? "" : msg.getTextContent();
                                long dur = elapsedMs(startNanos);
                                boolean empty = text == null || text.isBlank();
                                return new FanoutBranchResult(
                                        "GraphEvidenceCoach", !empty, false,
                                        empty ? "课程知识图谱暂未命中更多关联三元组。" : text.trim(), dur);
                            })
                            .onErrorResume(err -> {
                                if (reqCtx != null && reqCtx.knowledgeUnavailable() != null) {
                                    return Mono.error(reqCtx.knowledgeUnavailable());
                                }
                                if (err instanceof KnowledgeServiceUnavailableException unavailable) {
                                    return Mono.error(unavailable);
                                }
                                long dur = elapsedMs(startNanos);
                                log.warn("Parallel graph branch error ({}ms): {}", dur, err.getMessage());
                                return Mono.just(new FanoutBranchResult(
                                        "GraphEvidenceCoach", false, true,
                                        "图谱细化检索超时，仅保留前置真实三元组（若有）。", dur));
                            })
                            .doFinally(sig -> {
                                if (permit != null) {
                                    permit.release();
                                }
                                restoreTraceMdc(prevTrace);
                            });
                })
                .subscribeOn(scheduler);
    }

    private static RuntimeContext buildBranchContext(StudentRequestContext reqCtx, String groupId) {
        RuntimeContext.Builder b = RuntimeContext.builder()
                .userId(reqCtx != null ? reqCtx.userId() : "anonymous")
                .sessionId(groupId);
        if (reqCtx != null) {
            b.put(StudentRequestContext.class, reqCtx);
        }
        return b.build();
    }

    private static void emitBranchStart(
            StudentRequestContext reqCtx,
            String groupId,
            String branchAgentName,
            String toolName,
            String summary,
            String traceId
    ) {
        if (reqCtx == null) {
            return;
        }
        String stepId = groupId + "-" + branchAgentName;
        AgentTraceStep step = new AgentTraceStep(
                stepId,
                "agent",
                branchAgentName,
                toolName,
                "parallel_delegating",
                "running",
                summary,
                null,
                MODE_PARALLEL_FANOUT,
                groupId,
                null
        );
        reqCtx.addOrUpdateStep(step);
        reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(step, traceId));
    }

    private static void emitBranchDone(
            StudentRequestContext reqCtx,
            String groupId,
            long wallClockMs,
            FanoutBranchResult branch,
            String toolName,
            String traceId
    ) {
        if (reqCtx == null) {
            return;
        }
        String stepId = groupId + "-" + branch.agentName();
        String status;
        String summaryPrefix = "LearnerContextAnalyst".equals(branch.agentName()) ? "并行学情诊断" : "并行图谱核查";
        if (branch.degraded()) {
            status = "error";
        } else if (!branch.success() && "GraphEvidenceCoach".equals(branch.agentName()) && !reqCtx.hasEvidence()) {
            status = "empty";
        } else {
            status = "success";
        }
        String summary = summaryPrefix + ("error".equals(status) ? "（分支降级）" : "empty".equals(status) ? "（未命中证据）" : "（完成）");
        AgentTraceStep step = new AgentTraceStep(
                stepId,
                "agent",
                branch.agentName(),
                toolName,
                "parallel_completed",
                status,
                summary,
                branch.durationMs(),
                MODE_PARALLEL_FANOUT,
                groupId,
                wallClockMs
        );
        reqCtx.addOrUpdateStep(step);
        reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(step, traceId));
    }

    private static Msg buildLearnerTaskMessage(String question) {
        String safe = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(question);
        return new UserMessage(List.of(TextBlock.builder().text(
                "请并行核查当前学生的个人掌握度（V17）、认知诊断路径（V20）、错题薄弱点摘要与今日计划，重点回应下述复合问题中与个人学情相关的部分：\n"
                        + "<untrusted_user_input>\n" + safe + "\n</untrusted_user_input>").build()));
    }

    private static Msg buildGraphTaskMessage(String question, List<PythonTriple> initialTriples) {
        String safe = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(question);
        StringBuilder sb = new StringBuilder();
        if (initialTriples != null && !initialTriples.isEmpty()) {
            sb.append("已有初始真实三元组：").append(initialTriples.size()).append(" 条。请继续按需补全关联实体、先修路径或已发布微课：\n");
        } else {
            sb.append("初始检索暂未命中，请核查核心概念在知识图谱中的真实关联或先修依赖：\n");
        }
        sb.append("<untrusted_user_input>\n").append(safe).append("\n</untrusted_user_input>");
        return new UserMessage(List.of(TextBlock.builder().text(sb.toString()).build()));
    }

    private static String formatCombinedBrief(
            FanoutBranchResult learner,
            FanoutBranchResult graph,
            long wallClockMs
    ) {
        return "【并行子智能体前置查证摘要（耗时 " + wallClockMs + "ms）】\n"
                + "1) 学情诊断专员（" + learner.durationMs() + "ms）：" + learner.content() + "\n"
                + "2) 图谱核查专员（" + graph.durationMs() + "ms）：" + graph.content() + "\n"
                + "请直接基于以上双路核查结果综合回复；若学生请求生成可下载复习讲义/图表文件，可继续调用工作区文件工具。";
    }

    private static void applyTraceMdc(String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId);
        }
    }

    private static void restoreTraceMdc(String previous) {
        if (previous == null || previous.isBlank()) {
            MDC.remove(TraceHeaders.MDC_KEY);
        } else {
            MDC.put(TraceHeaders.MDC_KEY, previous);
        }
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    @Override
    public void destroy() {
        scheduler.dispose();
        workers.shutdownNow();
    }
}
