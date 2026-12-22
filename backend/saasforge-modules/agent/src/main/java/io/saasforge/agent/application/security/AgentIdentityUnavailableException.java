package io.saasforge.agent.application.security;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class AgentIdentityUnavailableException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_IDENTITY_UNAVAILABLE";

    public AgentIdentityUnavailableException() {
        super(ErrorType.FORBIDDEN, ERROR_CODE, "agent identity is unavailable");
    }

    public AgentIdentityUnavailableException(Throwable cause) {
        super(ErrorType.FORBIDDEN, ERROR_CODE, "agent identity is unavailable", cause);
    }
}
