package io.saasforge.agent.application.approval;

import io.saasforge.agent.application.security.AgentCallerContexts;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.query.AgentApprovalQueryService;
import io.saasforge.agent.application.query.AgentGovernanceQueries;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.agent.application.runtime.AgentRunWakeupService;
import io.saasforge.agent.application.runtime.AgentWakeReason;
import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalConflictException;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.thread.AgentThread;
import io.saasforge.agent.port.AgentMetrics;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;
import io.saasforge.agent.port.runtime.AgentThreadRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class AgentApprovalService {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private final AgentApprovalRepository approvals;
    private final AgentRunRepository runs;
    private final AgentThreadRepository threads;
    private final AgentRunWakeupService wakeups;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentMetrics metrics;

    public AgentApprovalService(
            AgentApprovalRepository approvals,
            AgentRunRepository runs,
            AgentThreadRepository threads,
            AgentRunWakeupService wakeups,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            AgentMetrics metrics
    ) {
        this.approvals = Objects.requireNonNull(approvals, "approvals must not be null");
        this.runs = Objects.requireNonNull(runs, "runs must not be null");
        this.threads = Objects.requireNonNull(threads, "threads must not be null");
        this.wakeups = Objects.requireNonNull(wakeups, "wakeups must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
    }

    public AgentGovernanceViews.ApprovalDecisionResult decide(
            SecurityContext context,
            AgentGovernanceQueries.DecideApproval command
    ) {
        AgentCallerContexts.requireAuthenticated(context);
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        AgentGovernanceQueries.DecideApproval requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        AgentRuntimeScope scope = new AgentRuntimeScope(requiredContext.tenantId(), requiredContext.appId());
        return transactions.execute(status -> decideInTransaction(requiredContext, scope, requiredCommand));
    }

    private AgentGovernanceViews.ApprovalDecisionResult decideInTransaction(
            SecurityContext context,
            AgentRuntimeScope scope,
            AgentGovernanceQueries.DecideApproval command
    ) {
        AgentApprovalDecision existing = approvals.findDecisionByEventId(scope, command.decisionEventId())
                .orElse(null);
        if (existing != null) {
            return replayExistingDecision(context, scope, command, existing);
        }

        // Resolve only the scoped association before locking. Wakeup/consumption locks Run then
        // Approval, so taking Approval first here would deadlock against those callers.
        AgentApproval located = approvals.findById(scope, command.approvalId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent approval not found: " + command.approvalId()));
        AgentRun lockedRun = runs.findByIdForUpdate(scope, located.runId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent run not found: " + located.runId()));
        AgentApproval current = approvals.findByIdForUpdate(scope, command.approvalId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent approval not found: " + command.approvalId()));
        if (!current.runId().equals(lockedRun.id())) {
            throw new AgentApprovalConflictException("approval run association changed");
        }
        Instant now = clock.instant();
        ensureDecisionAllowed(current, now);
        ensureNotSelfApproval(context, scope, current);

        AgentApprovalDecision decision = new AgentApprovalDecision(
                idSupplier.get(),
                scope,
                current.id(),
                command.decisionEventId(),
                current.acceptedDecisionCount() + 1,
                command.decision(),
                context.actor().actorType(),
                context.actor().actorId(),
                command.safeReason(),
                decisionDigest(context, current, command),
                now
        );
        AgentApproval next = record(current, decision);
        approvals.insertDecision(decision);
        if (!approvals.updateIfVersionMatches(next, current.versionNo())) {
            throw new AgentApprovalConflictException("approval version does not match");
        }
        if (next.status() == AgentApprovalStatus.APPROVED) {
            wakeups.wake(scope.tenantId(), next.runId(), AgentWakeReason.APPROVAL_DECIDED);
        }
        if (next.status() == AgentApprovalStatus.REJECTED) {
            wakeups.wake(scope.tenantId(), next.runId(), AgentWakeReason.APPROVAL_REJECTED);
        }
        metrics.recordApproval(command.decision().name().toLowerCase(java.util.Locale.ROOT), "success");
        return new AgentGovernanceViews.ApprovalDecisionResult(
                AgentApprovalQueryService.detail(next, appendDecision(scope, next.id(), decision)),
                true,
                false
        );
    }

    private AgentGovernanceViews.ApprovalDecisionResult replayExistingDecision(
            SecurityContext context,
            AgentRuntimeScope scope,
            AgentGovernanceQueries.DecideApproval command,
            AgentApprovalDecision existing
    ) {
        if (!existing.approvalId().equals(command.approvalId())
                || existing.value() != command.decision()
                || existing.actorType() != context.actor().actorType()
                || !existing.actorId().equals(context.actor().actorId())) {
            throw new AgentApprovalConflictException("decision event idempotency conflict");
        }
        AgentApproval approval = approvals.findById(scope, existing.approvalId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent approval not found: " + existing.approvalId()));
        return new AgentGovernanceViews.ApprovalDecisionResult(
                AgentApprovalQueryService.detail(approval, approvals.findDecisions(scope, existing.approvalId())),
                false,
                true
        );
    }

    private void ensureDecisionAllowed(AgentApproval approval, Instant now) {
        if (approval.status() != AgentApprovalStatus.PENDING) {
            throw new AgentApprovalConflictException("approval is not pending");
        }
        if (!now.isBefore(approval.expiresAt())) {
            throw new AgentApprovalConflictException("approval has expired");
        }
    }

    private void ensureNotSelfApproval(
            SecurityContext context,
            AgentRuntimeScope scope,
            AgentApproval approval
    ) {
        AgentRun run = runs.findById(scope, approval.runId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent run not found: " + approval.runId()));
        AgentThread thread = threads.findById(scope, run.threadId())
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent thread not found: " + run.threadId()));
        if (thread.creatorPrincipalType() == context.actor().actorType()
                && thread.creatorPrincipalId().equals(context.actor().actorId())) {
            throw new ApplicationException(
                    ErrorType.FORBIDDEN,
                    "AGENT_APPROVAL_SELF_DECISION_DENIED",
                    "approval requester cannot decide their own approval"
            );
        }
    }

    private static AgentApproval record(AgentApproval approval, AgentApprovalDecision decision) {
        try {
            return approval.record(decision);
        } catch (IllegalStateException | IllegalArgumentException ex) {
            throw new AgentApprovalConflictException(ex.getMessage());
        }
    }

    private List<AgentApprovalDecision> appendDecision(
            AgentRuntimeScope scope,
            Long approvalId,
            AgentApprovalDecision decision
    ) {
        List<AgentApprovalDecision> decisions = new ArrayList<>(approvals.findDecisions(scope, approvalId));
        if (decisions.stream().noneMatch(existing -> existing.id().equals(decision.id()))) {
            decisions.add(decision);
        }
        return List.copyOf(decisions);
    }

    private static AgentPayloadDigest decisionDigest(
            SecurityContext context,
            AgentApproval approval,
            AgentGovernanceQueries.DecideApproval command
    ) {
        ObjectNode node = OBJECT_MAPPER.createObjectNode();
        node.put("tenantId", approval.scope().tenantId());
        node.put("sourceAppId", approval.scope().sourceAppId());
        node.put("approvalId", approval.id());
        node.put("runId", approval.runId());
        node.put("decisionEventId", command.decisionEventId());
        node.put("decision", command.decision().name());
        node.put("actorType", context.actor().actorType().name());
        node.put("actorId", context.actor().actorId());
        node.put("safeReason", command.safeReason());
        return new AgentPayloadDigest(AgentCanonicalJson.sha256Hex(node));
    }
}
