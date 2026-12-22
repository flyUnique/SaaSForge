package io.saasforge.agent.port.governance;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.scope.AgentRuntimeScope;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentApprovalRepository {

    void insert(AgentApproval approval);

    Optional<AgentApproval> findById(AgentRuntimeScope scope, Long approvalId);

    Optional<AgentApproval> findByIdForUpdate(AgentRuntimeScope scope, Long approvalId);

    List<AgentApproval> findPendingByRunId(AgentRuntimeScope scope, Long runId);

    List<AgentApproval> listPending(AgentRuntimeScope scope, long afterIdExclusive, int limit);

    List<AgentApprovalExpiryCandidate> listDueCandidates(
            Instant now,
            Instant afterExpiresAt,
            long afterIdExclusive,
            int limit
    );

    int cancelAllPendingForRun(AgentRuntimeScope scope, Long runId, Instant cancelledAt);

    void insertDecision(AgentApprovalDecision decision);

    Optional<AgentApprovalDecision> findDecisionByEventId(AgentRuntimeScope scope, String decisionEventId);

    List<AgentApprovalDecision> findDecisions(AgentRuntimeScope scope, Long approvalId);

    boolean updateIfVersionMatches(AgentApproval next, long expectedVersionNo);
}
