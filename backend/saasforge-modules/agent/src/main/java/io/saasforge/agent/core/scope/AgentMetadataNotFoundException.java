package io.saasforge.agent.core.scope;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AgentMetadataNotFoundException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_METADATA_NOT_FOUND";

    public AgentMetadataNotFoundException(String message) {
        super(ErrorType.NOT_FOUND, ERROR_CODE, message);
    }
}
