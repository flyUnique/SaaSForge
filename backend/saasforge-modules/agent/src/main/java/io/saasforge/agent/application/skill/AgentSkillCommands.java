package io.saasforge.agent.application.skill;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class AgentSkillCommands {

    private AgentSkillCommands() {
    }

public record CreateDefinition(
            MetadataScope scope,
            String code,
            String name,
            String description
    ) {

        public CreateDefinition {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            code = AgentContracts.requireNonBlank(code, "code");
            name = AgentContracts.requireNonBlank(name, "name");
            if (description != null) {
                description = description.trim();
            }
        }
    }

    public record CreateRelease(
            MetadataScope scope,
            Long definitionId,
            String body,
            JsonNode resourceRefs,
            JsonNode applicability,
            Set<AgentSkillRef> skillRefs,
            Set<AgentCapabilityRef> capabilityRefs,
            String idempotencyKey
    ) {

        public CreateRelease {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            body = AgentContracts.requireNonBlank(body, "body");
            Objects.requireNonNull(resourceRefs, "resourceRefs must not be null");
            resourceRefs = resourceRefs.deepCopy();
            Objects.requireNonNull(applicability, "applicability must not be null");
            applicability = applicability.deepCopy();
            skillRefs = copySkillRefs(skillRefs);
            capabilityRefs = copyCapabilityRefs(capabilityRefs);
            idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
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

    public record PublishRelease(
            MetadataScope scope,
            Long definitionId,
            Long releaseId,
            long expectedVersionNo
    ) {

        public PublishRelease {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            releaseId = AgentContracts.requirePositiveId(releaseId, "releaseId");
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
        }
    }

    public sealed interface LifecycleCommand permits ReleaseAction, DeleteEmpty {
        MetadataScope scope();
        Long definitionId();
        long expectedVersionNo();
        String reason();
        String idempotencyKey();
    }

    public record ReleaseAction(
            MetadataScope scope,
            Long definitionId,
            Long releaseId,
            long expectedVersionNo,
            String reason,
            String idempotencyKey
    ) implements LifecycleCommand {

        public ReleaseAction {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            releaseId = AgentContracts.requirePositiveId(releaseId, "releaseId");
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
            reason = io.saasforge.agent.core.directory.AgentDirectories.requireReason(reason);
            idempotencyKey = io.saasforge.agent.core.directory.AgentDirectories.requireOperationKey(idempotencyKey);
        }
    }

    public record DeleteEmpty(
            MetadataScope scope,
            Long definitionId,
            long expectedVersionNo,
            String reason,
            String idempotencyKey
    ) implements LifecycleCommand {
        public DeleteEmpty {
            io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            expectedVersionNo = AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
            reason = io.saasforge.agent.core.directory.AgentDirectories.requireReason(reason);
            idempotencyKey = io.saasforge.agent.core.directory.AgentDirectories.requireOperationKey(idempotencyKey);
        }
    }

    private static Set<AgentSkillRef> copySkillRefs(Set<AgentSkillRef> skillRefs) {
        Objects.requireNonNull(skillRefs, "skillRefs must not be null");
        return skillRefs.stream()
                .map(ref -> Objects.requireNonNull(ref, "skillRefs must not contain null"))
                .sorted(Comparator.comparing(AgentSkillRef::skillCode).thenComparingInt(AgentSkillRef::releaseNo))
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new),
                        Collections::unmodifiableSet
                ));
    }

    private static Set<AgentCapabilityRef> copyCapabilityRefs(Set<AgentCapabilityRef> capabilityRefs) {
        Objects.requireNonNull(capabilityRefs, "capabilityRefs must not be null");
        return capabilityRefs.stream()
                .map(ref -> Objects.requireNonNull(ref, "capabilityRefs must not contain null"))
                .sorted(Comparator.comparing(AgentCapabilityRef::capabilityCode)
                        .thenComparingInt(AgentCapabilityRef::capabilityVersion))
                .collect(Collectors.collectingAndThen(
                        Collectors.toCollection(LinkedHashSet::new),
                        Collections::unmodifiableSet
                ));
    }
}
