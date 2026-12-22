package io.saasforge.agent.application.runtime;

public interface AgentRunWakeupService {

    void wake(Long tenantId, Long runId, AgentWakeReason reason);
}
