package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Agent 运行时元信息与步级检查点（Step Checkpoint）持久化契约。
 */
public interface AgentRunCheckpointStore {

    void saveRunMetadata(RunMetadataEnvelope metadata, Duration ttl);

    Optional<RunMetadataEnvelope> loadRunMetadata(String runId);

    void saveCheckpoint(CheckpointEnvelope checkpoint, CheckpointSummary summary, Duration ttl, int maxCheckpointsPerRun);

    Optional<CheckpointEnvelope> loadCheckpoint(String runId, int stepIndex);

    Optional<CheckpointEnvelope> loadLatestCheckpoint(String runId);

    List<CheckpointSummary> listCheckpointSummaries(String runId);
}
