package io.saasforge.agent.core.run;

import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.Map;

public class AgentThreadBusyException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_THREAD_BUSY";

    private AgentThreadBusyException(Long threadId) {
        super(
                ErrorType.CONFLICT,
                ERROR_CODE,
                "agent thread already has an active run",
                Map.of("threadId", AgentContracts.requirePositiveId(threadId, "threadId"))
        );
    }

    public static AgentThreadBusyException forThread(Long threadId) {
        return new AgentThreadBusyException(threadId);
    }
}
