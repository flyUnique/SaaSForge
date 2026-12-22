package io.saasforge.agent.core.run;

public enum AgentToolCallStatus {
    PROPOSED,
    WAITING_APPROVAL,
    APPROVED,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
    REJECTED,
    EXPIRED,
    CANCELLED
}
