package io.saasforge.agent.port.runtime;

import java.util.Optional;

public interface AgentAsyncJobStatusPort {

    Optional<AgentAsyncJobStatusView> find(Long tenantId, Long asyncJobId);
}
