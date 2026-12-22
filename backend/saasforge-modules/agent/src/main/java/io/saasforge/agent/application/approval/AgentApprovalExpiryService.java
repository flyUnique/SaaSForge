package io.saasforge.agent.application.approval;

import io.saasforge.agent.application.runtime.AgentRunHostService;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.run.AgentToolCall;
import io.saasforge.agent.core.run.AgentToolCallStatus;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentToolCallRepository;
import io.saasforge.asynctask.core.AsyncJobControlService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** Completes an overdue approval lifecycle under the persisted Run scope and lock order. */
public final class AgentApprovalExpiryService {

    private static final Logger log = LoggerFactory.getLogger(AgentApprovalExpiryService.class);

    public static final String SAFE_ERROR_CODE = "AGENT_APPROVAL_EXPIRED";

    private final AgentApprovalRepository approvals;
    private final AgentRunRepository runs;
    private final AgentToolCallRepository toolCalls;
    private final AgentRunHostService coordinator;
    private final AsyncJobControlService jobControl;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final io.saasforge.agent.port.session.AgentSessionLeaseRepository leases;
    private final io.saasforge.agent.application.runtime.AgentAfterCommitActions afterCommit;

    public AgentApprovalExpiryService(
            AgentApprovalRepository approvals,
            AgentRunRepository runs,
            AgentToolCallRepository toolCalls,
            AgentRunHostService coordinator,
            AsyncJobControlService jobControl,
            TransactionOperations transactions,
            Clock clock,
            io.saasforge.agent.port.session.AgentSessionLeaseRepository leases,
            io.saasforge.agent.application.runtime.AgentAfterCommitActions afterCommit) {
        this.approvals = Objects.requireNonNull(approvals, "approvals must not be null");
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.toolCalls = Objects.requireNonNull(toolCalls, "toolCalls must not be null");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");
        this.jobControl = Objects.requireNonNull(jobControl, "jobControl must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.leases = Objects.requireNonNull(leases);
        this.afterCommit = Objects.requireNonNull(afterCommit);
    }

    public boolean expire(AgentApprovalExpiryCandidate candidate) {
        AgentApprovalExpiryCandidate requiredCandidate =
                Objects.requireNonNull(candidate, "candidate must not be null");
        var run = runs.findById(candidate.scope(), candidate.runId()).orElse(null);
        if (run == null
                || !run.scope().equals(candidate.scope())
                || !run.asyncJobId().equals(candidate.asyncJobId())) return false;
        return leases.withSessionLock(
                AgentRunHostService.key(run),
                () ->
                        Boolean.TRUE.equals(
                                transactions.execute(
                                        status -> expireInTransaction(requiredCandidate))));
    }

    private boolean expireInTransaction(AgentApprovalExpiryCandidate candidate) {
        var run = runs.findByIdForUpdate(candidate.scope(), candidate.runId()).orElse(null);
        if (run == null
                || !run.scope().equals(candidate.scope())
                || !run.id().equals(candidate.runId())
                || !run.asyncJobId().equals(candidate.asyncJobId())
                || run.status() != AgentRunStatus.WAITING_APPROVAL) {
            return false;
        }
        AgentApproval approval =
                approvals.findByIdForUpdate(candidate.scope(), candidate.approvalId()).orElse(null);
        Instant now = clock.instant();
        if (!matchesPendingCandidate(approval, candidate, now)) {
            return false;
        }
        AgentToolCall toolCall =
                toolCalls.findByIdForUpdate(candidate.scope(), candidate.toolCallId()).orElse(null);
        if (!matchesWaitingTool(toolCall, approval, candidate)) {
            return false;
        }

        AgentApproval expiredApproval = approval.expire(now);
        AgentToolCall expiredToolCall = toolCall.expire(now);
        if (!approvals.updateIfVersionMatches(expiredApproval, approval.versionNo())) {
            throw new IllegalStateException("agent approval expiry lost the persistence race");
        }
        if (!toolCalls.updateIfVersionMatches(expiredToolCall, toolCall.versionNo())) {
            throw new IllegalStateException("agent tool call expiry lost the persistence race");
        }
        coordinator.fail(candidate.scope(), candidate.runId(), SAFE_ERROR_CODE);
        afterCommit.run(
                () -> jobControl.cancel(candidate.scope().tenantId(), candidate.scope().sourceAppId(), candidate.asyncJobId()));
        return true;
    }

    private static boolean matchesPendingCandidate(
            AgentApproval approval, AgentApprovalExpiryCandidate candidate, Instant now) {
        return approval != null
                && approval.status() == AgentApprovalStatus.PENDING
                && approval.versionNo() == candidate.versionNo()
                && approval.scope().equals(candidate.scope())
                && approval.id().equals(candidate.approvalId())
                && approval.runId().equals(candidate.runId())
                && approval.toolCallId().equals(candidate.toolCallId())
                && approval.asyncJobId().equals(candidate.asyncJobId())
                && approval.expiresAt().equals(candidate.expiresAt())
                && !now.isBefore(approval.expiresAt());
    }

    private static boolean matchesWaitingTool(
            AgentToolCall toolCall,
            AgentApproval approval,
            AgentApprovalExpiryCandidate candidate) {
        return toolCall != null
                && toolCall.status() == AgentToolCallStatus.WAITING_APPROVAL
                && toolCall.scope().equals(candidate.scope())
                && toolCall.id().equals(candidate.toolCallId())
                && toolCall.runId().equals(candidate.runId())
                && toolCall.stepId().equals(approval.stepId())
                && Objects.equals(toolCall.approvalId(), candidate.approvalId());
    }
}
