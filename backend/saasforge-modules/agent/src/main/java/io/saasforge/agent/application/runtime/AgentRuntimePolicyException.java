package io.saasforge.agent.application.runtime;

public final class AgentRuntimePolicyException extends IllegalStateException {
    public AgentRuntimePolicyException(String safeCode) {
        super(safeCode);
    }
}
