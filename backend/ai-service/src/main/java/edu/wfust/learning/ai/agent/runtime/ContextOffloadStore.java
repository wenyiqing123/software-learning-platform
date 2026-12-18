package edu.wfust.learning.ai.agent.runtime;

import java.util.List;
import java.util.Optional;

/**
 * 三层上下文架构之冷外存（Layer 3）契约：
 * 超过阈值的工具大输出无损卸载到隔离外存，上下文仅保留紧凑摘要与按需分页引用指针。
 */
public interface ContextOffloadStore {

    record OffloadReceipt(
            String artifactId,
            String toolName,
            int originalChars,
            int storedChars,
            String previewText,
            boolean truncatedAtMax,
            String storageBackend
    ) {
    }

    record OffloadReadResult(
            String artifactId,
            String toolName,
            int totalChars,
            int offset,
            int endOffset,
            String content,
            boolean hasMore,
            String storageBackend
    ) {
    }

    OffloadReceipt offload(String userId, String sessionId, String toolName, String rawOutput);

    Optional<OffloadReadResult> readSlice(String userId, String sessionId, String artifactId, int offset, int limitChars);

    List<String> listArtifactIds(String userId, String sessionId);

    boolean deleteArtifact(String userId, String sessionId, String artifactId);
}
