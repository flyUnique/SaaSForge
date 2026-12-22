package io.saasforge.agent.application;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.support.AgentContracts;

public record AgentRunReplayCommand(String idempotencyKey, JsonNode content) {
    public AgentRunReplayCommand {
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        if (content != null) content = content.deepCopy();
    }

    @Override
    public JsonNode content() {
        return content == null ? null : content.deepCopy();
    }
}
