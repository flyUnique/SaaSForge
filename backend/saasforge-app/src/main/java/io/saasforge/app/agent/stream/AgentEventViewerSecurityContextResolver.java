package io.saasforge.app.agent.stream;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public class AgentEventViewerSecurityContextResolver {

    private static final String PLACEHOLDER_HASH = "0".repeat(64);
    private static final String STREAM_TRACE_ID = "agent-event-stream";

    private final AgentCurrentSecurityContextResolver currentSecurityContextResolver;

    public AgentEventViewerSecurityContextResolver(
            AgentCurrentSecurityContextResolver currentSecurityContextResolver
    ) {
        this.currentSecurityContextResolver = Objects.requireNonNull(
                currentSecurityContextResolver,
                "currentSecurityContextResolver must not be null"
        );
    }

    public SecurityContext resolve(AgentEventViewerSnapshot snapshot) {
        AgentEventViewerSnapshot requiredSnapshot = Objects.requireNonNull(snapshot, "snapshot must not be null");
        SecurityContext resolved = currentSecurityContextResolver.resolve(runIdentitySnapshot(requiredSnapshot));
        requireMatchesSnapshot(resolved, requiredSnapshot);
        return resolved;
    }

    private static AgentRunIdentitySnapshot runIdentitySnapshot(AgentEventViewerSnapshot snapshot) {
        return new AgentRunIdentitySnapshot(
                snapshot.sourceAppId(),
                "agent-event-viewer",
                "Agent Event Viewer",
                0L,
                snapshot.tenantId(),
                snapshot.principalType(),
                snapshot.principalId(),
                AuthenticationMethod.BEARER,
                snapshot.sessionId(),
                STREAM_TRACE_ID,
                PLACEHOLDER_HASH,
                PLACEHOLDER_HASH,
                PLACEHOLDER_HASH,
                PLACEHOLDER_HASH
        );
    }

    private static void requireMatchesSnapshot(SecurityContext resolved, AgentEventViewerSnapshot snapshot) {
        if (!snapshot.sourceAppId().equals(resolved.appId())
                || !snapshot.tenantId().equals(resolved.tenantId())
                || resolved.actor().actorType() != snapshot.principalType()
                || !snapshot.principalId().equals(resolved.actor().actorId())
                || resolved.authMethod() != AuthenticationMethod.BEARER
                || !snapshot.sessionId().equals(resolved.sessionId())) {
            throw new AgentIdentityUnavailableException();
        }
    }
}
