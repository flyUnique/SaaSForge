package io.saasforge.app.im.security;

import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.im.core.ImExecutionIdentity;

public interface ImIdentitySnapshotStore {
    String save(AgentRunIdentitySnapshot snapshot);
    AgentRunIdentitySnapshot load(ImExecutionIdentity identity);
}
