package io.saasforge.agent.core.definition;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentDefinition(
        Long id,
        MetadataOwner scope,
        String code,
        String name,
        String description,
        AgentDefinitionStatus status,
        int lastReleaseNo,
        Long createdBy,
        Instant createdAt,
        Long updatedBy,
        Instant updatedAt,
        long versionNo
) {
    public AgentDefinition {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        code = AgentContracts.requireNonBlank(code, "code");
        name = AgentContracts.requireNonBlank(name, "name");
        if (description != null) {
            description = description.trim();
        }
        Objects.requireNonNull(status, "status must not be null");
        lastReleaseNo = AgentContracts.requireNonNegative(lastReleaseNo, "lastReleaseNo");
        createdBy = AgentContracts.requirePositiveId(createdBy, "createdBy");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        if (updatedBy != null) {
            updatedBy = AgentContracts.requirePositiveId(updatedBy, "updatedBy");
        }
        if (updatedAt != null) {
            updatedAt = AgentContracts.requireInstant(updatedAt, "updatedAt");
        }
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
    }

    public static AgentDefinition create(
            Long id,
            MetadataOwner scope,
            String code,
            String name,
            String description,
            Long createdBy,
            Instant createdAt
    ) {
        return new AgentDefinition(
                id,
                scope,
                code,
                name,
                description,
                AgentDefinitionStatus.ACTIVE,
                0,
                createdBy,
                createdAt,
                null,
                null,
                0L
        );
    }
}
