package io.saasforge.agent.port.context;

import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.List;

public interface AgentSessionSourcePolicy {
    default <T> T withAccessible(
            SecurityContext context, AgentSessionKey key, java.util.function.Supplier<T> action) {
        throw new UnsupportedOperationException("AGENT_ATOMIC_SOURCE_AUTHORIZATION_UNAVAILABLE");
    }

    /**
     * Read authorization only; may join an existing read transaction and never permits execution.
     */
    default void requireReadable(SecurityContext context, AgentSessionKey key) {
        throw new UnsupportedOperationException("AGENT_SOURCE_READ_AUTHORIZATION_UNAVAILABLE");
    }

    /** Require the exact session dependency and return its persisted expiry. */
    default Instant requireRegistered(AgentScopeInvocation invocation, AgentSourceReference source) {
        throw new SecurityException("AGENT_SESSION_SOURCE_NOT_REGISTERED");
    }

    void register(AgentScopeInvocation invocation, List<AgentSourceReference> sources);

    void requireAccessible(SecurityContext context, AgentSessionKey key);

    void invalidate(AgentSessionKey key, String sourceKind, Long sourceId, String sourceVersion);
}
