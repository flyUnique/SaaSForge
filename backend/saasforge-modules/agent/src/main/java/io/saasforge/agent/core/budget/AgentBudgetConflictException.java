package io.saasforge.agent.core.budget;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

public class AgentBudgetConflictException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_BUDGET_CONFLICT";

    public AgentBudgetConflictException(String message) {
        super(ErrorType.CONFLICT, ERROR_CODE, message);
    }
}
