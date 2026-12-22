package io.saasforge.agent.core.idempotency;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Map;

public class AgentIdempotencyConflictException extends ApplicationException {

    public static final String ERROR_CODE = "AGENT_IDEMPOTENCY_CONFLICT";

    private final String idempotencyKey;

    public AgentIdempotencyConflictException(String idempotencyKey, String message) {
        super(
                ErrorType.CONFLICT,
                ERROR_CODE,
                message + ": " + AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey"),
                Map.of("idempotencyKey", AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey"))
        );
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }
}
