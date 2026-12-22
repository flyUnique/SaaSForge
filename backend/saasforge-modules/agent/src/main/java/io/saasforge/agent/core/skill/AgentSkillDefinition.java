package io.saasforge.agent.core.skill;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AgentSkillDefinition(
        Long id,
        MetadataOwner scope,
        String code,
        String name,
        String description,
        AgentSkillDefinitionStatus status,
        int lastReleaseNo,
        PrincipalType createdByType,
        Long createdById,
        Instant createdAt,
        PrincipalType updatedByType,
        Long updatedById,
        Instant updatedAt,
        long versionNo
) {

    public AgentSkillDefinition {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        code = AgentContracts.requireNonBlank(code, "code");
        name = AgentContracts.requireNonBlank(name, "name");
        if (description != null) {
            description = description.trim();
        }
        Objects.requireNonNull(status, "status must not be null");
        lastReleaseNo = AgentContracts.requireNonNegative(lastReleaseNo, "lastReleaseNo");
        createdByType = Objects.requireNonNull(createdByType, "createdByType must not be null");
        createdById = AgentContracts.requirePositiveId(createdById, "createdById");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        ActorUpdate update = requireOptionalUpdateActor(updatedByType, updatedById);
        updatedByType = update.actorType();
        updatedById = update.actorId();
        updatedAt = AgentContracts.requireInstant(updatedAt, "updatedAt");
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
    }

    public static AgentSkillDefinition create(
            Long id,
            MetadataOwner scope,
            String code,
            String name,
            String description,
            PrincipalType createdByType,
            Long createdById,
            Instant now
    ) {
        return new AgentSkillDefinition(
                id,
                scope,
                code,
                name,
                description,
                AgentSkillDefinitionStatus.ACTIVE,
                0,
                createdByType,
                createdById,
                now,
                null,
                null,
                now,
                0L
        );
    }

    private static ActorUpdate requireOptionalUpdateActor(PrincipalType actorType, Long actorId) {
        if (actorType == null && actorId == null) {
            return new ActorUpdate(null, null);
        }
        if (actorType == null || actorId == null) {
            throw new IllegalArgumentException("updated actor fields must both be set or both be null");
        }
        return new ActorUpdate(actorType, AgentContracts.requirePositiveId(actorId, "updatedById"));
    }

    private record ActorUpdate(PrincipalType actorType, Long actorId) {
    }
}
