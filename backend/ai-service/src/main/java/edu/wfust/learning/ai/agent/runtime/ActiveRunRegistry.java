package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 本节点活跃 Agent 运行时注册表：支持 Mid-run ABORT 快速触发协作取消与运行中上下文查验。
 */
public class ActiveRunRegistry {

    public static final class ActiveRunHandle {
        private final String runId;
        private final String studentId;
        private final StudentRequestContext context;
        private final Runnable cancelAction;
        private final AtomicBoolean abortTriggered = new AtomicBoolean(false);

        public ActiveRunHandle(
                String runId,
                String studentId,
                StudentRequestContext context,
                Runnable cancelAction
        ) {
            this.runId = runId;
            this.studentId = studentId;
            this.context = context;
            this.cancelAction = cancelAction;
        }

        public String runId() {
            return runId;
        }

        public String studentId() {
            return studentId;
        }

        public StudentRequestContext context() {
            return context;
        }

        public boolean triggerAbort() {
            context.requestSteerAbort();
            context.tryTransitionLoopState(
                    AgentLoopState.PAUSED_FOR_STEER,
                    AgentStopReason.USER_STEER_ABORT,
                    null,
                    0L,
                    "已响应学生中途暂停指令并保存当前进度",
                    true
            );
            if (abortTriggered.compareAndSet(false, true) && cancelAction != null) {
                try {
                    cancelAction.run();
                } catch (RuntimeException ignored) {
                }
                return true;
            }
            return false;
        }
    }

    private final ConcurrentHashMap<String, ActiveRunHandle> activeRuns = new ConcurrentHashMap<>();

    public void register(String runId, String studentId, StudentRequestContext context, Runnable cancelAction) {
        if (runId == null || runId.isBlank() || context == null) {
            return;
        }
        activeRuns.put(runId.trim(), new ActiveRunHandle(runId.trim(), studentId, context, cancelAction));
    }

    public void unregister(String runId) {
        if (runId != null && !runId.isBlank()) {
            activeRuns.remove(runId.trim());
        }
    }

    public Optional<ActiveRunHandle> find(String runId) {
        if (runId == null || runId.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(activeRuns.get(runId.trim()));
    }

    public boolean triggerAbort(String runId) {
        ActiveRunHandle handle = runId == null ? null : activeRuns.get(runId.trim());
        if (handle == null) {
            return false;
        }
        return handle.triggerAbort();
    }
}
