package edu.wfust.learning.ai.agent.workspace;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 定时清理超过 TTL 的会话级隔离沙箱工作区目录，防止长期运行占满容器磁盘。
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "agentscope.workspace.scheduling-enabled", havingValue = "true", matchIfMissing = true)
public class SessionWorkspaceCleanupScheduler {
    private final SessionWorkspaceFileService fileService;

    public SessionWorkspaceCleanupScheduler(SessionWorkspaceFileService fileService) {
        this.fileService = fileService;
    }

    @Scheduled(fixedDelay = 1_800_000L, initialDelay = 600_000L)
    public void cleanupExpiredWorkspaces() {
        fileService.cleanupExpiredSessions();
    }
}
