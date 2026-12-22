package io.saasforge.agent.application.runtime;

public final class AgentFinalResponseValidationException extends RuntimeException {

    private final String safeCode;

    public AgentFinalResponseValidationException(String safeCode) {
        super(
                io.saasforge.agent.core.support.AgentContracts.requireSafeCode(
                        safeCode, "safeCode"));
        this.safeCode = safeCode;
    }

    public String safeCode() {
        return safeCode;
    }
}
