package io.saasforge.app.agent.web;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

import java.util.Set;

public final class AgentSkillRequests {

    private AgentSkillRequests() {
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
            String body,
            JsonNode resourceRefs,
            JsonNode applicability,
            Set<SkillRefRequest> skillRefs,
            Set<CapabilityRefRequest> capabilityRefs,
            String idempotencyKey
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record SkillRefRequest(
            String skillCode,
            int releaseNo
    ) {
    }

    public record CapabilityRefRequest(
            String capabilityCode,
            int capabilityVersion
    ) {
    }

    @Schema(requiredProperties = {"metadataScope", "expectedVersionNo", "reason", "idempotencyKey"})
    public record SkillLifecycleRequest(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope")
            @Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            @Schema(pattern = "^[0-9]+$") String expectedVersionNo,
            @Schema(minLength = 1, maxLength = 1000) String reason,
            @Schema(pattern = "^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$") String idempotencyKey
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record ChangeReleaseStatus(
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) String scope,
            String expectedVersionNo
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }
}
