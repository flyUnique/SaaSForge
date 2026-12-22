package io.saasforge.agent.core.definition;


import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentAlias(
        Long id,
        MetadataOwner scope,
        Long definitionId,
        String code,
        Long releaseId,
        AgentAliasStatus status,
        Long createdBy,
        Instant createdAt,
        Long updatedBy,
        Instant updatedAt,
        long versionNo
) {
    public AgentAlias {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        code = AgentContracts.requireNonBlank(code, "code");
        releaseId = AgentContracts.requirePositiveId(releaseId, "releaseId");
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
