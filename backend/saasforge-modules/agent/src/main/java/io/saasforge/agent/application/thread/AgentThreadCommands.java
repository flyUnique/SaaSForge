package io.saasforge.agent.application.thread;

import io.saasforge.agent.core.support.AgentContracts;

public final class AgentThreadCommands {

    private AgentThreadCommands() {
    }

    public record CreateThread(
            Long definitionId,
            String aliasCode,
            String idempotencyKey
    ) {
        public CreateThread {
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
            aliasCode = AgentContracts.requireNonBlank(aliasCode, "aliasCode");
            idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        }
    }
}
