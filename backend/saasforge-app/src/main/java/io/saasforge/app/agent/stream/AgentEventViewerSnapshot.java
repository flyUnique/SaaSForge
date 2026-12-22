package io.saasforge.app.agent.stream;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record AgentEventViewerSnapshot(
        Long sourceAppId,
        Long tenantId,
        PrincipalType principalType,
        Long principalId,
        Long sessionId
) {
    public AgentEventViewerSnapshot {
        sourceAppId = AgentContracts.requirePositiveId(sourceAppId, "sourceAppId");
        tenantId = AgentContracts.requirePositiveId(tenantId, "tenantId");
        Objects.requireNonNull(principalType, "principalType must not be null");
        principalId = AgentContracts.requirePositiveId(principalId, "principalId");
        sessionId = AgentContracts.requirePositiveId(sessionId, "sessionId");
    }

    public static AgentEventViewerSnapshot from(SecurityContext context) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return new AgentEventViewerSnapshot(
                requiredContext.appId(),
                requiredContext.tenantId(),
                requiredContext.actor().actorType(),
                requiredContext.actor().actorId(),
                requiredContext.sessionId()
        );
    }
}
