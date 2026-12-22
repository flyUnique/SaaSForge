package io.saasforge.agent.core.scope;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;

/** A visibility request; never a resource owner or a write contract. */
public record AgentMetadataLookup(Long appId, Long tenantId) {
    public AgentMetadataLookup {
        appId = AgentContracts.requirePositiveId(appId, "appId");
        if (tenantId != null) tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
    }
    public static AgentMetadataLookup forOwner(MetadataOwner owner) {
        var required = AgentMetadataOwners.require(owner);
        return new AgentMetadataLookup(required.appId(), required.tenantId());
    }
}
