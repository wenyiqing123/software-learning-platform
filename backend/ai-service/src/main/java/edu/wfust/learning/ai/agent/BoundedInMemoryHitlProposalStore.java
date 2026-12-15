package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalStatus;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 有界内存态 HITL 提案存储与原子并发锁（用于 agentscope.session.store=memory 与 Redis 瞬时异常降级兜底）。
 */
public final class BoundedInMemoryHitlProposalStore implements HitlProposalStore {
    private static final long RETAIN_AFTER_EXPIRY_MS = Duration.ofMinutes(10).toMillis();

    private final int maxProposals;
    private final Clock clock;
    private final LinkedHashMap<String, HitlProposal> proposals;
    private final ConcurrentHashMap<String, LockEntry> locks = new ConcurrentHashMap<>();

    public BoundedInMemoryHitlProposalStore() {
        this(512, Clock.systemUTC());
    }

    public BoundedInMemoryHitlProposalStore(int maxProposals, Clock clock) {
        this.maxProposals = Math.max(32, maxProposals);
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.proposals = new LinkedHashMap<>(64, 0.75f, true);
    }

    @Override
    public synchronized void save(HitlProposal proposal) {
        Objects.requireNonNull(proposal, "proposal must not be null");
        purgeStaleLocked();
        if (!proposals.containsKey(proposal.proposalId()) && proposals.size() >= maxProposals) {
            Iterator<Map.Entry<String, HitlProposal>> it = proposals.entrySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        proposals.put(proposal.proposalId(), proposal);
    }

    @Override
    public synchronized Optional<HitlProposal> findById(String proposalId) {
        if (proposalId == null || proposalId.isBlank()) {
            return Optional.empty();
        }
        purgeStaleLocked();
        return Optional.ofNullable(proposals.get(proposalId.trim()));
    }

    @Override
    public synchronized List<HitlProposal> listByStudent(String studentId, String sessionIdFilter) {
        if (studentId == null || studentId.isBlank()) {
            return List.of();
        }
        purgeStaleLocked();
        String normStudent = studentId.trim();
        String normSession = sessionIdFilter == null || sessionIdFilter.isBlank() ? null : sessionIdFilter.trim();
        List<HitlProposal> result = new ArrayList<>();
        for (HitlProposal p : proposals.values()) {
            if (!normStudent.equals(p.studentId())) {
                continue;
            }
            if (normSession != null && !normSession.equals(p.sessionId())) {
                continue;
            }
            result.add(p);
        }
        result.sort(Comparator.comparingLong(HitlProposal::createdAt).reversed());
        return result;
    }

    @Override
    public boolean tryAcquireExecutionLock(String proposalId, String lockToken, Duration lockTtl) {
        if (proposalId == null || proposalId.isBlank() || lockToken == null || lockToken.isBlank()) {
            return false;
        }
        long now = clock.instant().toEpochMilli();
        long ttlMs = lockTtl == null || lockTtl.toMillis() < 1000L ? 15_000L : lockTtl.toMillis();
        long expireAt = now + ttlMs;
        final boolean[] acquired = {false};
        locks.compute(proposalId.trim(), (key, existing) -> {
            if (existing == null || existing.expiresAtMs() <= now) {
                acquired[0] = true;
                return new LockEntry(lockToken, expireAt);
            }
            return existing;
        });
        return acquired[0];
    }

    @Override
    public void releaseExecutionLock(String proposalId, String lockToken) {
        if (proposalId == null || proposalId.isBlank() || lockToken == null || lockToken.isBlank()) {
            return;
        }
        locks.computeIfPresent(proposalId.trim(), (key, existing) ->
                lockToken.equals(existing.token()) ? null : existing);
    }

    private void purgeStaleLocked() {
        long cutoff = clock.instant().toEpochMilli() - RETAIN_AFTER_EXPIRY_MS;
        Iterator<Map.Entry<String, HitlProposal>> it = proposals.entrySet().iterator();
        while (it.hasNext()) {
            HitlProposal p = it.next().getValue();
            if (p.status() == HitlProposalStatus.PENDING && p.expiresAt() < cutoff) {
                it.remove();
            }
        }
    }

    private record LockEntry(String token, long expiresAtMs) {
    }
}
