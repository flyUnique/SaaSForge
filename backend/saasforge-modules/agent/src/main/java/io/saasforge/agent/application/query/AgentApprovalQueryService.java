package io.saasforge.agent.application.query;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.scope.AgentMetadataNotFoundException;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.governance.AgentApprovalRepository;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public final class AgentApprovalQueryService {

    private final AgentApprovalRepository approvals;

    public AgentApprovalQueryService(AgentApprovalRepository approvals) {
        this.approvals = Objects.requireNonNull(approvals, "approvals must not be null");
    }

    public AgentGovernanceViews.ApprovalPage find(
            SecurityContext context,
            AgentGovernanceQueries.Approvals query
    ) {
        AgentRuntimeScope scope = runtimeScope(context);
        AgentGovernanceQueries.Approvals requiredQuery = Objects.requireNonNull(query, "query must not be null");
        int fetchLimit = Math.min(requiredQuery.limit() + 1, 501);
        List<AgentApproval> rows = approvals.listPending(
                scope,
                requiredQuery.afterApprovalIdExclusive(),
                fetchLimit
        );
        boolean hasNext = rows.size() > requiredQuery.limit();
        List<AgentGovernanceViews.ApprovalSummary> items = rows.stream()
                .limit(requiredQuery.limit())
                .map(AgentApprovalQueryService::summary)
                .toList();
        Long nextApprovalId = hasNext && !items.isEmpty() ? items.getLast().approvalId() : null;
        return new AgentGovernanceViews.ApprovalPage(items, nextApprovalId);
    }

    public AgentGovernanceViews.ApprovalDetail get(SecurityContext context, Long approvalId) {
        AgentRuntimeScope scope = runtimeScope(context);
        Long requiredApprovalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
        AgentApproval approval = approvals.findById(scope, requiredApprovalId)
                .orElseThrow(() -> new AgentMetadataNotFoundException("agent approval not found: " + requiredApprovalId));
        return detail(approval, approvals.findDecisions(scope, requiredApprovalId));
    }

    public static AgentGovernanceViews.ApprovalDetail detail(
            AgentApproval approval,
            List<AgentApprovalDecision> decisions
    ) {
        return new AgentGovernanceViews.ApprovalDetail(
                summary(approval),
                decisions.stream().map(AgentApprovalQueryService::decision).toList()
        );
    }

    public static AgentGovernanceViews.ApprovalSummary summary(AgentApproval approval) {
        AgentApproval requiredApproval = Objects.requireNonNull(approval, "approval must not be null");
        return new AgentGovernanceViews.ApprovalSummary(
                requiredApproval.id(),
                requiredApproval.runId(),
                requiredApproval.stepId(),
                requiredApproval.toolCallId(),
                requiredApproval.asyncJobId(),
                requiredApproval.mode(),
                requiredApproval.riskLevel(),
                requiredApproval.frozenArgumentFingerprint().digest(),
                requiredApproval.status(),
                requiredApproval.requiredDecisionCount(),
                requiredApproval.acceptedDecisionCount(),
                requiredApproval.expiresAt(),
                requiredApproval.createdAt(),
                requiredApproval.consumedAt(),
                requiredApproval.terminalAt(),
                requiredApproval.versionNo()
        );
    }

    public static AgentGovernanceViews.ApprovalDecisionView decision(AgentApprovalDecision decision) {
        AgentApprovalDecision requiredDecision = Objects.requireNonNull(decision, "decision must not be null");
        return new AgentGovernanceViews.ApprovalDecisionView(
                requiredDecision.id(),
                requiredDecision.approvalId(),
                requiredDecision.decisionEventId(),
                requiredDecision.decisionSlot(),
                requiredDecision.value(),
                requiredDecision.actorType(),
                requiredDecision.actorId(),
                requiredDecision.safeReason(),
                requiredDecision.decidedAt()
        );
    }

    private static AgentRuntimeScope runtimeScope(SecurityContext context) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return new AgentRuntimeScope(requiredContext.tenantId(), requiredContext.appId());
    }
}
