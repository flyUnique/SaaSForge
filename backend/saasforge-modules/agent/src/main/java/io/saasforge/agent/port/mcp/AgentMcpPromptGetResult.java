package io.saasforge.agent.port.mcp;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record AgentMcpPromptGetResult(
        JsonNode messages,
        boolean isError
) {
    public AgentMcpPromptGetResult {
        messages = Objects.requireNonNull(messages, "messages must not be null").deepCopy();
        if (!messages.isArray()) {
            throw new IllegalArgumentException("messages must be a JSON array");
        }
    }

    public static AgentMcpPromptGetResult succeeded(JsonNode messages, boolean isError) {
        return new AgentMcpPromptGetResult(messages, isError);
    }

    @Override
    public JsonNode messages() {
        return messages.deepCopy();
    }
}
