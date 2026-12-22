package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentOutputEvent;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import java.time.Instant;

/**
 * Optional durable channel projection, joining the source/lease-guarded output transaction.
 * Implementations may perform bounded database work only; never network or subscriber IO.
 */
@FunctionalInterface
public interface AgentProvisionalOutputObserver {
    void persisted(AgentScopeInvocation invocation, AgentOutputEvent event, Instant expiresAt);
}
