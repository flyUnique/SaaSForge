package io.saasforge.agent.core.approval;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AgentApprovalConflictException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_APPROVAL_CONFLICT";

    public AgentApprovalConflictException(String message) {
        super(ErrorType.CONFLICT, ERROR_CODE, message);
    }
}
