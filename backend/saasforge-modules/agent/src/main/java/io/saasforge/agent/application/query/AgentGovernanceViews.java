package io.saasforge.agent.application.query;

import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AgentGovernanceViews {

    private AgentGovernanceViews() {
    }

    public record ApprovalPage(List<ApprovalSummary> items, Long nextApprovalId) {
        public ApprovalPage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (nextApprovalId != null) {
                nextApprovalId = AgentContracts.requirePositiveId(nextApprovalId, "nextApprovalId");
            }
        }
    }

    public record ApprovalSummary(
            Long approvalId,
            Long runId,
            Long stepId,
            Long toolCallId,
            Long asyncJobId,
            AgentApprovalMode mode,
            AgentCapabilityRiskLevel riskLevel,
            String frozenArgumentDigest,
            AgentApprovalStatus status,
            int requiredDecisionCount,
            int acceptedDecisionCount,
            Instant expiresAt,
            Instant createdAt,
            Instant consumedAt,
            Instant terminalAt,
            long versionNo
    ) {
        public ApprovalSummary {
            approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
            runId = AgentContracts.requirePositiveId(runId, "runId");
            stepId = AgentContracts.requirePositiveId(stepId, "stepId");
            toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
            asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
            Objects.requireNonNull(mode, "mode must not be null");
            Objects.requireNonNull(riskLevel, "riskLevel must not be null");
            frozenArgumentDigest = AgentContracts.requireNonBlank(frozenArgumentDigest, "frozenArgumentDigest");
            Objects.requireNonNull(status, "status must not be null");
            requiredDecisionCount = AgentContracts.requirePositive(requiredDecisionCount, "requiredDecisionCount");
            acceptedDecisionCount = AgentContracts.requireNonNegative(acceptedDecisionCount, "acceptedDecisionCount");
            expiresAt = AgentContracts.requireInstant(expiresAt, "expiresAt");
            createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            if (consumedAt != null) {
                consumedAt = AgentContracts.requireInstant(consumedAt, "consumedAt");
            }
            if (terminalAt != null) {
                terminalAt = AgentContracts.requireInstant(terminalAt, "terminalAt");
            }
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        }
    }

    public record ApprovalDetail(ApprovalSummary approval, List<ApprovalDecisionView> decisions) {
        public ApprovalDetail {
            Objects.requireNonNull(approval, "approval must not be null");
            decisions = List.copyOf(Objects.requireNonNull(decisions, "decisions must not be null"));
        }
    }

    public record ApprovalDecisionView(
            Long decisionId,
            Long approvalId,
            String decisionEventId,
            int decisionSlot,
            AgentApprovalDecisionValue decision,
            PrincipalType actorType,
            Long actorId,
            String safeReason,
            Instant decidedAt
    ) {
        public ApprovalDecisionView {
            decisionId = AgentContracts.requirePositiveId(decisionId, "decisionId");
            approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
            decisionEventId = AgentContracts.requireNonBlank(decisionEventId, "decisionEventId");
            decisionSlot = AgentContracts.requirePositive(decisionSlot, "decisionSlot");
            Objects.requireNonNull(decision, "decision must not be null");
            Objects.requireNonNull(actorType, "actorType must not be null");
            actorId = AgentContracts.requirePositiveId(actorId, "actorId");
            safeReason = AgentContracts.requireNonBlank(safeReason, "safeReason");
            decidedAt = AgentContracts.requireInstant(decidedAt, "decidedAt");
        }
    }

    public record ApprovalDecisionResult(
            ApprovalDetail detail,
            boolean changed,
            boolean idempotentReplay
    ) {
        public ApprovalDecisionResult {
            Objects.requireNonNull(detail, "detail must not be null");
        }
    }

    public record UsageSummary(List<UsageRow> rows) {
        public UsageSummary {
            rows = List.copyOf(Objects.requireNonNull(rows, "rows must not be null"));
        }
    }

    public record UsageRow(
            Long definitionId,
            AgentCapabilityRef capability,
            String usageCode,
            AgentBudgetUnit budgetUnit,
            BigDecimal totalAmount,
            long entryCount
    ) {
        public UsageRow {
            if (definitionId != null) {
                definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            }
            usageCode = AgentContracts.requireNonBlank(usageCode, "usageCode");
            Objects.requireNonNull(budgetUnit, "budgetUnit must not be null");
            totalAmount = AgentContracts.requireNonNegative(totalAmount, "totalAmount");
            entryCount = AgentContracts.requirePositive(entryCount, "entryCount");
        }
    }

    public record PolicyPage(List<PolicyView> items, Long nextPolicyId) {
        public PolicyPage {
            items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
            if (nextPolicyId != null) {
                nextPolicyId = AgentContracts.requirePositiveId(nextPolicyId, "nextPolicyId");
            }
        }
    }

    public record PolicyView(
            Long policyId,
            boolean platform,
            AgentPolicyScope targetScope,
            Long scopeRefId,
            String policyCode,
            int policyVersion,
            AgentPolicyStatus status,
            AgentPolicyContent content,
            Long createdBy,
            Instant createdAt,
            Long activatedBy,
            Instant activatedAt,
            Long retiredBy,
            Instant retiredAt,
            long versionNo
    ) {
        public PolicyView {
            if (platform) {
                if (policyId != null || targetScope != null || scopeRefId != null) {
                    throw new IllegalArgumentException("platform policy projection must not contain persisted target fields");
                }
            } else {
                policyId = AgentContracts.requirePositiveId(policyId, "policyId");
                Objects.requireNonNull(targetScope, "targetScope must not be null");
                if (targetScope == AgentPolicyScope.APP || targetScope == AgentPolicyScope.TENANT) {
                    if (scopeRefId != null) {
                        throw new IllegalArgumentException("scopeRefId must be null for " + targetScope);
                    }
                } else {
                    scopeRefId = AgentContracts.requirePositiveId(scopeRefId, "scopeRefId");
                }
            }
            policyCode = AgentContracts.requireNonBlank(policyCode, "policyCode");
            policyVersion = AgentContracts.requirePositive(policyVersion, "policyVersion");
            Objects.requireNonNull(status, "status must not be null");
            Objects.requireNonNull(content, "content must not be null");
            if (createdBy != null) {
                createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
            }
            if (createdAt != null) {
                createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
            }
            if (activatedBy != null) {
                activatedBy = AgentContracts.requirePositiveId(activatedBy, "activatedBy");
            }
            if (activatedAt != null) {
                activatedAt = AgentContracts.requireInstant(activatedAt, "activatedAt");
            }
            if (retiredBy != null) {
                retiredBy = AgentContracts.requirePositiveId(retiredBy, "retiredBy");
            }
            if (retiredAt != null) {
                retiredAt = AgentContracts.requireInstant(retiredAt, "retiredAt");
            }
            versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        }
    }
}
