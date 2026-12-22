package io.saasforge.agent.core.payload;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AgentPayloadException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_SENSITIVE_PAYLOAD_INVALID";

    public AgentPayloadException(String message) {
        super(ErrorType.BAD_REQUEST, ERROR_CODE, message);
    }

    public AgentPayloadException(String message, Throwable cause) {
        super(ErrorType.BAD_REQUEST, ERROR_CODE, message, cause);
    }
}
