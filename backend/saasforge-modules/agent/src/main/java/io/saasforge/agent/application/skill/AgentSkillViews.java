package io.saasforge.agent.application.skill;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.skill.AgentSkillAction;
import io.saasforge.agent.core.skill.AgentSkillDefinitionStatus;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public final class AgentSkillViews {

    private AgentSkillViews() {
    }

    public record DefinitionPage(List<DefinitionSummary> items, Long nextDefinitionId) {

        public DefinitionPage {
            items = List.copyOf(items);
        }
    }

    public record DefinitionDetail(
            DefinitionSummary summary,
            List<ReleaseDetail> releases
    ) {

        public DefinitionDetail {
            releases = List.copyOf(releases);
        }
    }

    public record DefinitionSummary(
            Long definitionId,
            String scope,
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

    public record Operation(
            Long operationId,
            String idempotencyKey,
            AgentSkillAction action,
            String metadataScope,
            Long definitionId,
            Long releaseId,
            String status,
            long versionNo,
            Instant occurredAt
    ) {
    }

    public record ReleaseDetail(
            Long releaseId,
            Long definitionId,
            String scope,
            int releaseNo,
            AgentSkillReleaseStatus status,
            boolean bodyAvailable,
            int bodyBytes,
            String bodyDigest,
            String resourcesDigest,
            String applicabilityDigest,
            List<SkillDependencyView> skillDependencies,
            List<CapabilityDependencyView> capabilityDependencies,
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

        public ReleaseDetail {
            skillDependencies = List.copyOf(skillDependencies);
            capabilityDependencies = List.copyOf(capabilityDependencies);
        }
    }

    public record SkillDependencyView(
            Long skillReleaseId,
            String skillCode,
            int releaseNo
    ) {
    }

    public record CapabilityDependencyView(
            Long capabilityVersionId,
            String capabilityCode,
            int capabilityVersion
    ) {
    }

    public record ContentPreview(Long definitionId, Long releaseId, int releaseNo, String contentHash,
            ContentView content) {
    }

    public record ContentView(
            String body,
            JsonNode resourceRefs,
            JsonNode applicability
    ) {

        public ContentView {
            Objects.requireNonNull(resourceRefs, "resourceRefs must not be null");
            resourceRefs = resourceRefs.deepCopy();
            Objects.requireNonNull(applicability, "applicability must not be null");
            applicability = applicability.deepCopy();
        }

        @Override
        public JsonNode resourceRefs() {
            return resourceRefs.deepCopy();
        }

        @Override
        public JsonNode applicability() {
            return applicability.deepCopy();
        }
    }
}
