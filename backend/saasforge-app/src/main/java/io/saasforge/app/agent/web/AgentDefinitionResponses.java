package io.saasforge.app.agent.web;

import com.fasterxml.jackson.annotation.JsonInclude;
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

public final class AgentDefinitionResponses {

    private AgentDefinitionResponses() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DefinitionPageResponse(
            List<DefinitionSummaryResponse> items,
            Long nextDefinitionId
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DefinitionDetailResponse(
            DefinitionSummaryResponse definition,
            List<ReleaseDetailResponse> releases,
            List<AliasResponse> aliases
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DefinitionSummaryResponse(
            Long definitionId,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String code,
            String name,
            String description,
            AgentDefinitionStatus status,
            int lastReleaseNo,
            boolean studioAvailable,
            boolean previewAvailable,
            long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReleaseDetailResponse(
            Long releaseId,
            Long definitionId,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            int releaseNo,
            AgentReleaseStatus status,
            ReleaseContentResponse content,
            List<CapabilityBindingResponse> capabilityBindings,
            List<SkillBindingResponse> skillBindings,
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

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ReleaseContentResponse(
            String modelProfileCode,
            Set<String> requiredProviderCapabilities,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            String outputSchemaDigest,
            RetentionPolicyResponse retentionPolicy,
            TimingPolicyResponse timingPolicy,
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

    public record RetentionPolicyResponse(
            String messageContent,
            String toolArguments,
            String toolResult,
            String approvalFrozenArguments
    ) {
    }

    public record TimingPolicyResponse(String approvalTtl) {
    }

    public record CapabilityBindingResponse(
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode
    ) {
    }

    public record SkillBindingResponse(
            Long skillReleaseId,
            String skillCode,
            int releaseNo,
            String contentHash
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AliasResponse(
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

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CapabilityPageResponse(
            List<CapabilityResponse> items,
            Long nextCapabilityVersionId
    ) {
    }

    public record CapabilityResponse(
            Long capabilityVersionId,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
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

    public record ModelProfileResponse(
            String code,
            int maxInputTokens,
            int maxOutputTokens
    ) {
    }
}
