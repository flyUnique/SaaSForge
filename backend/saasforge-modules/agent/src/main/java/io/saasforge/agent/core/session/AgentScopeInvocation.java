package io.saasforge.agent.core.session;

import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Immutable trusted host invocation; no saasforge runtime types cross this boundary. */
public record AgentScopeInvocation(
        AgentRun run, AgentSessionLease lease, SecurityContext securityContext, int deliveryAttempt) {
    public AgentScopeInvocation(AgentRun run, AgentSessionLease lease, SecurityContext securityContext) {
        this(run, lease, securityContext, 0);
    }

    public AgentScopeInvocation {
        if (deliveryAttempt < 0) throw new IllegalArgumentException("deliveryAttempt must not be negative");
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(lease, "lease");
        Objects.requireNonNull(securityContext, "securityContext");
        var key = lease.key();
        if (!run.scope().equals(key.scope())
                || !run.id().equals(lease.runId())
                || !run.asyncJobId().equals(lease.asyncJobId())
                || !run.threadId().equals(key.threadId())
                || !run.agentReleaseId().equals(key.agentReleaseId())
                || run.identitySnapshot().principalType() != key.principalType()
                || !run.identitySnapshot().principalId().equals(key.principalId()))
            throw new SecurityException("AGENT_SCOPE_INVOCATION_MISMATCH");
        requireIdentity(run, securityContext);
    }

    public void requireCurrentIdentity(SecurityContext current) {
        requireIdentity(run, current);
    }

    private static void requireIdentity(AgentRun run, SecurityContext context) {
        Objects.requireNonNull(context, "context");
        var identity = run.identitySnapshot();
        if (!run.scope().sourceAppId().equals(context.appId())
                || !run.scope().tenantId().equals(context.tenantId())
                || identity.principalType() != context.actor().actorType()
                || !identity.principalId().equals(context.actor().actorId())
                || identity.authenticationMethod() != context.authMethod()
                || !identity.sessionId().equals(context.sessionId()))
            throw new SecurityException("AGENT_SCOPE_IDENTITY_MISMATCH");
    }
}
