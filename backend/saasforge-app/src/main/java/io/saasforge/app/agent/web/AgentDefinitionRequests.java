package io.saasforge.app.agent.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;

import java.util.Set;

public final class AgentDefinitionRequests {

    private AgentDefinitionRequests() {
    }

    public record CreateDefinition(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String code,
            String name,
            String description
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record CreateRelease(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String systemInstruction,
            String modelProfileCode,
            AgentDataClassification inputMessageClassification,
            AgentDataClassification outputMessageClassification,
            JsonNode outputSchema,
            AgentRetentionPolicyRequest retentionPolicy,
            AgentTimingPolicyRequest timingPolicy,
            Set<AgentCapabilityRefRequest> capabilityRefs,
            Set<AgentSkillRefRequest> skillRefs,
            Set<String> audiences,
            Set<PrincipalType> allowedPrincipalTypes,
            Set<AuthenticationMethod> allowedAuthenticationMethods,
            int maxModelTurns,
            int maxToolCalls,
            int maxWriteActions,
            String maxWallClockMillis,
            String maxInputTokens,
            String maxOutputTokens,
            String maxOutputBytes,
            AgentCapabilityRiskLevel minimumRiskLevel,
            AgentApprovalMode minimumApprovalMode,
            String idempotencyKey
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record AgentRetentionPolicyRequest(
            String messageContent,
            String toolArguments,
            String toolResult,
            String approvalFrozenArguments
    ) {
    }

    public record AgentTimingPolicyRequest(String approvalTtl) {
    }

    public record AgentCapabilityRefRequest(
            String capabilityCode,
            int capabilityVersion
    ) {
    }

    public record AgentSkillRefRequest(
            String skillCode,
            int releaseNo
    ) {
    }

    public record PublishRelease(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record PutAlias(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String releaseId,
            String expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }
}
