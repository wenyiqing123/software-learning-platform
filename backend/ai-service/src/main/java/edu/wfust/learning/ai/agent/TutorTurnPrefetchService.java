package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.scaffold.AdaptiveMetacognitiveScaffoldPolicy;
import edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels;
import io.agentscope.core.state.AgentStateStore;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 在 JDK 21 虚拟线程上并行预取单轮问答的无强依赖只读上下文（工作区文件清单、
 * Redis 会话存在性、学生学情支架信号与近期费曼缺口），消除串行叠加前摇延迟。
 */
final class TutorTurnPrefetchService {
    private static final ExecutorService VIRTUAL_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    record TurnPrefetchSnapshot(
            List<WorkspaceModels.WorkspaceFileView> workspaceFiles,
            boolean hasPersistedHistory,
            boolean scaffoldPrefetched,
            LearnerScaffoldSignal learnerSignal,
            List<String> feynmanGaps,
            List<LearningContextClient.FullTextRecallHit> fullTextHits,
            long prefetchMs
    ) {
        static final TurnPrefetchSnapshot EMPTY = new TurnPrefetchSnapshot(
                List.of(), false, false, null, List.of(), List.of(), 0L);
    }

    private TutorTurnPrefetchService() {
    }

    static TurnPrefetchSnapshot prefetch(
            StudentRequestContext reqCtx,
            String scopedSessionId,
            boolean fetchWorkspace,
            boolean fetchScaffoldSignal,
            String focusEntity,
            SessionWorkspaceFileService workspaceFileService,
            AgentStateStore agentStateStore,
            LearningContextClient learningContextClient,
            AdaptiveMetacognitiveScaffoldPolicy scaffoldPolicy,
            Duration timeoutCap
    ) {
        return prefetch(
                reqCtx, scopedSessionId, fetchWorkspace, fetchScaffoldSignal,
                focusEntity, null, workspaceFileService, agentStateStore,
                learningContextClient, scaffoldPolicy, timeoutCap
        );
    }

    static TurnPrefetchSnapshot prefetch(
            StudentRequestContext reqCtx,
            String scopedSessionId,
            boolean fetchWorkspace,
            boolean fetchScaffoldSignal,
            String focusEntity,
            String fullTextQuery,
            SessionWorkspaceFileService workspaceFileService,
            AgentStateStore agentStateStore,
            LearningContextClient learningContextClient,
            AdaptiveMetacognitiveScaffoldPolicy scaffoldPolicy,
            Duration timeoutCap
    ) {
        if (reqCtx == null) {
            return TurnPrefetchSnapshot.EMPTY;
        }
        long startNs = System.nanoTime();
        String userId = reqCtx.userId();
        boolean isAnon = userId == null || userId.isBlank() || "anonymous".equalsIgnoreCase(userId);
        long budgetMs = timeoutCap == null ? 2_500L : Math.max(200L, timeoutCap.toMillis());
        long deadlineNs = startNs + TimeUnit.MILLISECONDS.toNanos(budgetMs);

        CompletableFuture<List<WorkspaceModels.WorkspaceFileView>> wsFuture =
                (fetchWorkspace && !isAnon && workspaceFileService != null && reqCtx.rawSessionId() != null && !reqCtx.rawSessionId().isBlank())
                        ? supplyVirtual(() -> {
                            WorkspaceModels.WorkspaceFileListResponse list =
                                    workspaceFileService.listFiles(userId, reqCtx.rawSessionId());
                            return (list == null || list.files() == null) ? List.<WorkspaceModels.WorkspaceFileView>of() : list.files();
                        }, List.of())
                        : CompletableFuture.completedFuture(List.of());

        CompletableFuture<Boolean> existsFuture =
                (!isAnon && agentStateStore != null && scopedSessionId != null)
                        ? supplyVirtual(() -> agentStateStore.exists(userId, scopedSessionId), false)
                        : CompletableFuture.completedFuture(false);

        CompletableFuture<LearnerScaffoldSignal> signalFuture =
                (fetchScaffoldSignal && !isAnon && learningContextClient != null)
                        ? supplyVirtual(() -> learningContextClient.fetchLearnerScaffoldSignal(reqCtx, focusEntity), null)
                        : CompletableFuture.completedFuture(null);

        CompletableFuture<List<String>> gapsFuture =
                (fetchScaffoldSignal && !isAnon && scaffoldPolicy != null && scaffoldPolicy.stateStore() != null)
                        ? supplyVirtual(() -> {
                            List<String> g = scaffoldPolicy.stateStore().loadRecentFeynmanGaps(userId);
                            return g == null ? List.<String>of() : g;
                        }, List.of())
                        : CompletableFuture.completedFuture(List.of());

        CompletableFuture<List<LearningContextClient.FullTextRecallHit>> fullTextFuture =
                (!isAnon && learningContextClient != null && fullTextQuery != null && !fullTextQuery.isBlank())
                        ? supplyVirtual(() -> learningContextClient.fetchFullTextRecall(reqCtx, fullTextQuery, 3), List.of())
                        : CompletableFuture.completedFuture(List.of());

        List<WorkspaceModels.WorkspaceFileView> files = await(wsFuture, deadlineNs, List.of());
        boolean exists = await(existsFuture, deadlineNs, false);
        LearnerScaffoldSignal signal = await(signalFuture, deadlineNs, null);
        List<String> gaps = await(gapsFuture, deadlineNs, List.of());
        List<LearningContextClient.FullTextRecallHit> fullTextHits = await(fullTextFuture, deadlineNs, List.of());
        long elapsedMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
        return new TurnPrefetchSnapshot(files, exists, fetchScaffoldSignal && !isAnon, signal, gaps, fullTextHits, elapsedMs);
    }

    static String formatFullTextRecallBlock(List<LearningContextClient.FullTextRecallHit> hits) {
        if (hits == null || hits.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("课程长文本/个人笔记全文补充证据（Elasticsearch 优先，离线自动降级 MySQL，仅供参考勿覆盖图谱事实）：\n");
        sb.append("<untrusted_course_search_evidence>\n");
        for (int i = 0; i < Math.min(hits.size(), 3); i++) {
            var h = hits.get(i);
            sb.append("- [").append(h.docTypeLabel()).append("] ").append(h.title());
            if (h.snippet() != null && !h.snippet().isBlank()) {
                sb.append("：").append(h.snippet());
            }
            sb.append('\n');
        }
        sb.append("</untrusted_course_search_evidence>");
        return sb.toString();
    }

    private static <T> CompletableFuture<T> supplyVirtual(Supplier<T> supplier, T fallback) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                T result = supplier.get();
                return result == null ? fallback : result;
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }, VIRTUAL_EXECUTOR);
    }

    private static <T> T await(CompletableFuture<T> future, long deadlineNs, T fallback) {
        long remainingNs = deadlineNs - System.nanoTime();
        if (remainingNs <= 0L) {
            return future.getNow(fallback);
        }
        try {
            T val = future.get(remainingNs, TimeUnit.NANOSECONDS);
            return val == null ? fallback : val;
        } catch (Exception ignored) {
            future.cancel(true);
            return fallback;
        }
    }
}
