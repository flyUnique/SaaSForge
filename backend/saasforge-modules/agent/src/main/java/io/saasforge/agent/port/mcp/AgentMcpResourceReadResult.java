package io.saasforge.agent.port.mcp;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record AgentMcpResourceReadResult(
        JsonNode contents,
        boolean isError
) {
    public AgentMcpResourceReadResult {
        contents = Objects.requireNonNull(contents, "contents must not be null").deepCopy();
        if (!contents.isArray()) {
            throw new IllegalArgumentException("contents must be a JSON array");
        }
    }

    public static AgentMcpResourceReadResult succeeded(JsonNode contents, boolean isError) {
        return new AgentMcpResourceReadResult(contents, isError);
    }

    @Override
    public JsonNode contents() {
        return contents.deepCopy();
    }
}
