package io.saasforge.app.agent.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;

public final class AgentSkillResponses {

    private AgentSkillResponses() {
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
            List<ReleaseDetailResponse> releases
    ) {
    }

    public record DefinitionSummaryResponse(
            Long definitionId,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String skillCode,
            String skillName,
            String description,
            AgentSkillDefinitionStatus status,
            int lastReleaseNo,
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
            AgentSkillReleaseStatus status,
            boolean bodyAvailable,
            int bodyBytes,
            String bodyDigest,
            String resourcesDigest,
            String applicabilityDigest,
            List<SkillDependencyResponse> skillDependencies,
            List<CapabilityDependencyResponse> capabilityDependencies,
            String idempotencyKey,
            String requestHash,
            String contentHash,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt,
            PrincipalType publishedByType,
            Long publishedById,
            Instant publishedAt,
            PrincipalType retiredByType,
            Long retiredById,
            Instant retiredAt,
            long versionNo
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SkillOperationResponse(
            Long operationId,
            String idempotencyKey,
            AgentSkillAction action,
            @io.swagger.v3.oas.annotations.media.Schema(allowableValues = {"APP", "TENANT"}) String metadataScope,
            Long definitionId,
            Long releaseId,
            @io.swagger.v3.oas.annotations.media.Schema(allowableValues = {"RETIRED", "DELETED"}) String status,
            long versionNo,
            Instant occurredAt
    ) {
    }

    public record ContentPreviewResponse(Long definitionId, Long releaseId, int releaseNo, String contentHash,
            String body, JsonNode resourceRefs, JsonNode applicability) {
    }

    public record SkillDependencyResponse(
            Long skillReleaseId,
            String skillCode,
            int releaseNo
    ) {
    }

    public record CapabilityDependencyResponse(
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion
    ) {
    }
}
