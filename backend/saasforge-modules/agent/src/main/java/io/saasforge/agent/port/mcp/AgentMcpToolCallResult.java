package io.saasforge.agent.port.mcp;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record AgentMcpToolCallResult(
        JsonNode content, JsonNode structuredContent, boolean isError, boolean outcomeUnknown, LocalDenial localDenial) {
    public enum LocalDenial {
        MCP_CREDENTIAL_AUTHORITY_DENIED,
        MCP_CREDENTIAL_UNAVAILABLE,
        MCP_TOOL_SCHEMA_DRIFT,
        MCP_DEADLINE_EXCEEDED
    }

    public AgentMcpToolCallResult(JsonNode content, JsonNode structuredContent, boolean isError) {
        this(content, structuredContent, isError, false);
    }

    public AgentMcpToolCallResult(JsonNode content, JsonNode structuredContent, boolean isError, boolean outcomeUnknown) {
        this(content, structuredContent, isError, outcomeUnknown, null);
    }

    public AgentMcpToolCallResult {
        if (localDenial != null && (!isError || outcomeUnknown)) {
            throw new IllegalArgumentException("local MCP denial requires a known unsent error");
        }
        content = Objects.requireNonNull(content, "content must not be null").deepCopy();
        structuredContent = Objects.requireNonNull(
                structuredContent,
                "structuredContent must not be null"
        ).deepCopy();
    }

    public static AgentMcpToolCallResult succeeded(
            JsonNode content,
            JsonNode structuredContent,
            boolean isError
    ) {
        return new AgentMcpToolCallResult(content, structuredContent, isError);
    }

    @Override
    public JsonNode content() {
        return content.deepCopy();
    }

    @Override
    public JsonNode structuredContent() {
        return structuredContent.deepCopy();
    }
}
