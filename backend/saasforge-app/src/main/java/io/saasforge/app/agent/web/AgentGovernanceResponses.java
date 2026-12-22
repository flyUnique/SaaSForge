package io.saasforge.app.agent.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.security.PrincipalType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class AgentGovernanceResponses {

    private AgentGovernanceResponses() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ApprovalPageResponse(
            List<ApprovalSummaryResponse> items,
            Long nextApprovalId
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ApprovalSummaryResponse(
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
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ApprovalPreviewResponse(ApprovalDetailResponse detail, String capabilityCode,
            Long capabilityVersion, PrincipalType requesterType, Long requesterId, JsonNode arguments,
            boolean argumentsAvailable, boolean previewTruncated, boolean canDecide, String decisionUnavailableReason) {
    }

    public record ApprovalDetailResponse(
            ApprovalSummaryResponse approval,
            List<ApprovalDecisionResponse> decisions
    ) {
    }

    public record ApprovalDecisionResponse(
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
    }

    public record ApprovalDecisionResultResponse(
            ApprovalDetailResponse detail,
            boolean changed,
            boolean idempotentReplay
    ) {
    }

    public record UsageSummaryResponse(List<UsageRowResponse> rows) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UsageRowResponse(
            Long definitionId,
            CapabilityRefResponse capability,
            String usageCode,
            AgentBudgetUnit budgetUnit,
            BigDecimal totalAmount,
            long entryCount
    ) {
    }

    public record CapabilityRefResponse(
            String code,
            int version
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PolicyPageResponse(
            List<PolicyResponse> items,
            Long nextPolicyId
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PolicyResponse(
            Long policyId,
            boolean platform,
            AgentPolicyScope targetScope,
            Long scopeRefId,
            String policyCode,
            int policyVersion,
            AgentPolicyStatus status,
            PolicyContentResponse content,
            Long createdBy,
            Instant createdAt,
            Long activatedBy,
            Instant activatedAt,
            Long retiredBy,
            Instant retiredAt,
            long versionNo
    ) {
    }

    public record PolicyContentResponse(
            boolean executionEnabled,
            String maxModelTurns,
            String maxToolCalls,
            String maxWriteActions,
            String maxWallClockMillis,
            String maxInputTokens,
            String maxOutputTokens,
            String maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
    }
}
