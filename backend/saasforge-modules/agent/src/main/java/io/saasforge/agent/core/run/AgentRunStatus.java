package io.saasforge.agent.core.run;

public enum AgentRunStatus {
    QUEUED,
    RUNNING,
    WAITING_APPROVAL,
    CANCEL_REQUESTED,
    CANCELLED,
    SUCCEEDED,
    FAILED,
    EXPIRED
}
