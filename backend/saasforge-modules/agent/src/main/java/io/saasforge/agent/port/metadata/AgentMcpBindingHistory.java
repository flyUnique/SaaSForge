package io.saasforge.agent.port.metadata;

import io.saasforge.metadata.MetadataOwner;

/** Even a revoked credential binding retains the identity of its original MCP consumer. */
public interface AgentMcpBindingHistory {
    boolean hasHistory(MetadataOwner owner, Long connectionId);
}
