package io.saasforge.agent.application.security;

import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Reload the original operator after transaction locks, including idempotent replay. */
public final class AgentManagementAccess {
    private final AgentCurrentSecurityContextResolver identities;
    private final AuthorizationPort authorization;
    private final AgentRunIdentitySnapshotFactory snapshots = new AgentRunIdentitySnapshotFactory();

    public AgentManagementAccess(AgentCurrentSecurityContextResolver identities, AuthorizationPort authorization) {
        this.identities = Objects.requireNonNull(identities);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public SecurityContext current(SecurityContext caller) {
        AgentCallerContexts.requireDirectoryOperator(caller);
        SecurityContext current;
        try {
            current = identities.resolve(snapshots.snapshot(caller));
        } catch (AgentIdentityUnavailableException unavailable) {
            throw denied(unavailable);
        }
        if (current == null || !caller.appId().equals(current.appId())
                || !caller.tenantId().equals(current.tenantId())
                || caller.actor().actorType() != current.actor().actorType()
                || !caller.actor().actorId().equals(current.actor().actorId())
                || caller.authMethod() != current.authMethod()
                || !caller.sessionId().equals(current.sessionId())) {
            throw denied(null);
        }
        AgentCallerContexts.requireDirectoryOperator(current);
        return current;
    }

    public boolean allowed(SecurityContext context, String resource, String action) {
        return authorization.authorize(context, new AuthorizationRequest(resource + ":" + action,
                resource, DataScopeType.ALL, context.tenantId())).isAllowed();
    }

    public void recheckCapability(SecurityContext caller, String action, boolean mcp) {
        var current = current(caller);
        require(current, "agent:capability", action);
        if (mcp) require(current, "agent:mcp", "publish");
    }

    private void require(SecurityContext context, String resource, String action) {
        if (!context.hasPermission(resource + ":" + action) || !context.hasDataScope(resource, DataScopeType.ALL)
                || !allowed(context, resource, action)) {
            throw denied(null);
        }
    }

    private static ApplicationException denied(Throwable cause) {
        return new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "Agent administration access denied", cause);
    }
}
