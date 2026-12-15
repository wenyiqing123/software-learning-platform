package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * HITL 人工审批行动提案存储与幂等执行锁契约。
 */
public interface HitlProposalStore {

    void save(HitlProposal proposal);

    Optional<HitlProposal> findById(String proposalId);

    List<HitlProposal> listByStudent(String studentId, String sessionIdFilter);

    boolean tryAcquireExecutionLock(String proposalId, String lockToken, Duration lockTtl);

    void releaseExecutionLock(String proposalId, String lockToken);
}
