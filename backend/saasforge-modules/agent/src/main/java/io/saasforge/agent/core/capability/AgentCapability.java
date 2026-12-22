package io.saasforge.agent.core.capability;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentCapability(
        Long id,
        MetadataOwner scope,
        String code,
        String name,
        AgentCapabilityKind kind,
        AgentCapabilityStatus status,
        Long createdBy,
        Instant createdAt,
        Long updatedBy,
        Instant updatedAt,
        long versionNo
) {
    public AgentCapability {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        code = AgentContracts.requireNonBlank(code, "code");
        name = AgentContracts.requireNonBlank(name, "name");
        Objects.requireNonNull(kind, "kind must not be null");
        Objects.requireNonNull(status, "status must not be null");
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
}
