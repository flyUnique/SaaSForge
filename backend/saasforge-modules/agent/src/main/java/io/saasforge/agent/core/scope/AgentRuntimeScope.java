package io.saasforge.agent.core.scope;

import io.saasforge.agent.core.support.AgentContracts;

public record AgentRuntimeScope(Long tenantId, Long sourceAppId) {

    public AgentRuntimeScope {
        tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        sourceAppId = AgentContracts.requirePositiveId(sourceAppId, "sourceAppId");
    }
}
