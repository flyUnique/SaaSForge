package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.metadata.MetadataOwner;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface AgentRunRepository {

    void insert(AgentRun run);

    /**
     * Approval decision facts may wake the worker; only the native worker validates resumable SDK
     * state.
     */
    boolean approvalResumeReady(AgentRuntimeScope scope, Long runId);

    Optional<AgentRuntimeScope> findScopeByTenantAndId(Long tenantId, Long runId);

    List<AgentRunWakeCandidate> listApprovalResumeCandidates(long afterRunIdExclusive, int limit);

    List<AgentRunDeliveryCandidate> listDeliveryReconciliationCandidates(
            long afterRunIdExclusive, int limit);

    Optional<AgentRun> findByThreadAndIdempotencyKey(
            AgentRuntimeScope scope, Long threadId, String idempotencyKey);

    Optional<AgentRun> findById(AgentRuntimeScope scope, Long runId);

    Optional<AgentRun> findByIdForUpdate(AgentRuntimeScope scope, Long runId);

    Optional<AgentRun> findActiveByThreadId(AgentRuntimeScope scope, Long threadId);

    /** Run lists do not require the caller's execution identity or original request. */
    record Summary(
            Long id, Long threadId, Long agentReleaseId, Long inputMessageId, Long asyncJobId,
            AgentRunStatus status, long lastEventSequence, String terminalReasonCode,
            Instant createdAt, Instant deadlineAt, Instant startedAt, Instant terminalAt,
            String traceId, long versionNo) {
        public static Summary from(AgentRun run) {
            return new Summary(
                    run.id(), run.threadId(), run.agentReleaseId(), run.inputMessageId(), run.asyncJobId(),
                    run.status(), run.lastEventSequence(), run.terminalReasonCode(),
                    run.createdAt(), run.deadlineAt(), run.startedAt(), run.terminalAt(),
                    run.identitySnapshot().traceId(), run.versionNo());
        }
    }

    List<Summary> listSummaries(AgentRuntimeScope scope, AgentRunPageQuery query);

    boolean updateIfVersionMatches(AgentRun next, long expectedVersionNo);

    boolean existsByRelease(MetadataOwner releaseScope, Long releaseId);
}
