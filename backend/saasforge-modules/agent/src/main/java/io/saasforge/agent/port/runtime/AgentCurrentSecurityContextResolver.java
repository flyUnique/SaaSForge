package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.security.SecurityContext;

public interface AgentCurrentSecurityContextResolver {

    /**
     * Reload authoritative session, scope and grants, including when called again within a caller
     * transaction after waiting for a runtime lock. Prior transaction-local identity reads must not
     * hide a committed revocation. Infrastructure failures retain their cause for retry policy.
     */
    SecurityContext resolve(AgentRunIdentitySnapshot snapshot);
}
