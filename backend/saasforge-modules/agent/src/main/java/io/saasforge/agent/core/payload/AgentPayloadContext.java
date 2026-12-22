package io.saasforge.agent.core.payload;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

/** Trusted storage identity; a null tenant explicitly denotes App-shared metadata. */
public record AgentPayloadContext(
        Long sourceAppId,
        Long tenantId,
        String aggregateType,
        Long aggregateId,
        String purpose
) {
    public AgentPayloadContext {
        sourceAppId = AgentContracts.requirePositiveId(sourceAppId, "sourceAppId");
        if (tenantId != null) tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        aggregateType = AgentContracts.requireNonBlank(aggregateType, "aggregateType");
        aggregateId = AgentContracts.requirePositiveId(aggregateId, "aggregateId");
        purpose = AgentContracts.requireNonBlank(purpose, "purpose");
    }

    public AgentPayloadContext(AgentRuntimeScope scope, String aggregateType, Long aggregateId, String purpose) {
        this(Objects.requireNonNull(scope, "scope must not be null").sourceAppId(), scope.tenantId(),
                aggregateType, aggregateId, purpose);
    }
}
