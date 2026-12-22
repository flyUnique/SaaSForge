package io.saasforge.agent.core.definition;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public final class AgentDefinitionCodeConflictException extends ApplicationException {
    public static final String ERROR_CODE = "AGENT_DEFINITION_CODE_CONFLICT";

    public AgentDefinitionCodeConflictException() {
        super(ErrorType.CONFLICT, ERROR_CODE, "Agent code already exists in this metadata owner");
    }
}
