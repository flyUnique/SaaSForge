package io.saasforge.agent.port.context;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.security.SecurityContext;

/**
 * Trusted persisted context observation.
 */
public record AgentContextSupplementRequest(
        AgentRuntimeScope scope,
        Long threadId,
        Long runId,
        Long releaseId,
        Long modelObservationId,
        SecurityContext context,
        String query,
        long maxBytes) {
    public AgentContextSupplementRequest {
        if (scope == null
                || threadId == null
                || runId == null
                || releaseId == null
                || modelObservationId == null
                || modelObservationId <= 0
                || context == null
                || query == null
                || maxBytes < 0
                || !scope.tenantId().equals(context.tenantId())
                || !scope.sourceAppId().equals(context.appId())) {
            throw new IllegalArgumentException("invalid trusted supplement request");
        }
    }
}
