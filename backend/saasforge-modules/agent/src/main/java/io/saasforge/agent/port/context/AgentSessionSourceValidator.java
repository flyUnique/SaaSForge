package io.saasforge.agent.port.context;

import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.security.SecurityContext;

import java.util.List;

/** Current metadata/authorization check only; implementations must never perform network I/O. */
public interface AgentSessionSourceValidator {
    boolean supports(String kind);

    void requireAccessible(
            SecurityContext context, AgentSessionKey key, AgentSourceReference source);

    /** The same authorization as checking each source, with one kind per batch. */
    default void requireAllAccessible(
            SecurityContext context, AgentSessionKey key, List<AgentSourceReference> sources) {
        for (var source : sources) requireAccessible(context, key, source);
    }
}
