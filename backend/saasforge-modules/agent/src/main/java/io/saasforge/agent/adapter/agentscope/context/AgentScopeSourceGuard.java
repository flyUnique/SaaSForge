package io.saasforge.agent.adapter.agentscope.context;

import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.port.context.AgentSessionSourcePolicy;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;

import java.util.Objects;

/**
 * Run before entering the state/model/tool admission transaction; denial commits invalidation
 * first.
 */
public final class AgentScopeSourceGuard implements Runnable {
    private final AgentScopeInvocation invocation;
    private final AgentSessionSourcePolicy sources;
    private final AgentCurrentSecurityContextResolver security;

    public AgentScopeSourceGuard(
            AgentScopeInvocation invocation,
            AgentSessionSourcePolicy sources,
            AgentCurrentSecurityContextResolver security) {
        this.invocation = Objects.requireNonNull(invocation);
        this.sources = Objects.requireNonNull(sources);
        this.security = Objects.requireNonNull(security);
    }

    @Override
    public void run() {
        var current = security.resolve(invocation.run().identitySnapshot());
        invocation.requireCurrentIdentity(current);
        sources.requireAccessible(current, invocation.lease().key());
    }
}
