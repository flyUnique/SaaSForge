package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.definition.AgentAliasStatus;
import io.saasforge.agent.core.definition.AgentDefinitionStatus;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Set;

public final class AgentDefinitionViews {

    private AgentDefinitionViews() {
    }

    public record DefinitionPage(
            List<DefinitionSummary> items,
            Long nextDefinitionId
    ) {
    }

    public record DefinitionDetail(
            DefinitionSummary definition,
            List<ReleaseDetail> releases,
            List<AliasView> aliases
    ) {
    }

    public record DefinitionSummary(
            Long definitionId,
            String scope,
            String code,
            String name,
            String description,
            AgentDefinitionStatus status,
            int lastReleaseNo,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record ReleaseDetail(
            Long releaseId,
            Long definitionId,
            String scope,
            int releaseNo,
            AgentReleaseStatus status,
            ReleaseContentView content,
            List<CapabilityBindingView> capabilityBindings,
            List<SkillBindingView> skillBindings,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            Long createdBy,
            Instant createdAt,
            Long publishedBy,
            Instant publishedAt,
            Long retiredBy,
            Instant retiredAt,
            long versionNo
    ) {
    }

    public record ReleaseContentView(
            String modelProfileCode,
            Set<String> requiredProviderCapabilities,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            String outputSchemaDigest,
            RetentionPolicyView retentionPolicy,
            TimingPolicyView timingPolicy,
            Set<String> audiences,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            long maxWallClockMillis,
            long maxInputTokens,
            long maxOutputTokens,
            long maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode,
            boolean systemInstructionPresent,
            int systemInstructionBytes,
            String systemInstructionDigest
    ) {
    }

    public record RetentionPolicyView(
            String messageContent,
            String toolArguments,
            String toolResult,
            String approvalFrozenArguments
    ) {
    }

    public record TimingPolicyView(String approvalTtl) {
    }

    public record CapabilityBindingView(
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
    }

    public record SkillBindingView(
            Long skillReleaseId,
            String skillCode,
            int releaseNo,
            String contentHash
    ) {
    }

    public record AliasView(
            Long aliasId,
            Long definitionId,
            String aliasCode,
            Long releaseId,
            AgentAliasStatus status,
            Long createdBy,
            Instant createdAt,
            Long updatedBy,
            Instant updatedAt,
            long versionNo
    ) {
    }

    public record CapabilityPage(
            List<CapabilityView> items,
            Long nextCapabilityVersionId
    ) {
    }

    public record CapabilityView(
            Long capabilityVersionId,
            String scope,
            String capabilityCode,
            int capabilityVersion,
            AgentCapabilityExecutionTarget executionTarget,
            AgentCapabilityVersionStatus status,
            AgentDataClassification dataClassification,
            Set<String> requiredPermissions,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            Set<String> audiences,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            AgentCapabilityIdempotencyMode idempotencyMode,
            long timeoutMillis,
            long maxInputBytes,
            long maxOutputBytes,
            String contentHash,
            Instant publishedAt
    ) {
    }

    public record ModelProfileView(
            String code,
            int maxInputTokens,
            int maxOutputTokens
    ) {
    }
}
