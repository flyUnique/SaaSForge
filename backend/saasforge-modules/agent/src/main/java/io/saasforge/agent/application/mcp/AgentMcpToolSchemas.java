package io.saasforge.agent.application.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

/** Shared immutable schema projection for publication and runtime drift checks. */
public final class AgentMcpToolSchemas {
    private AgentMcpToolSchemas() { }

    public static JsonNode tool(JsonNode tools, String name) {
        JsonNode found = null;
        for (JsonNode tool : tools) {
            if (name.equals(tool.path("name").asText())) {
                if (found != null) {
                    throw failure("AGENT_MCP_TOOL_NAME_AMBIGUOUS");
                }
                found = tool;
            }
        }
        if (found == null) {
            throw failure("AGENT_MCP_TOOL_NOT_FOUND");
        }
        return found;
    }

    public static String toolSchemaDigest(JsonNode tool) {
        return io.saasforge.agent.core.mcp.AgentMcpMemberSchemas.schemaDigest(tool,
                io.saasforge.agent.core.mcp.AgentMcpMemberSchemas.MemberType.TOOL);
    }

    public static ObjectNode outputSchema(JsonNode tool) {
        JsonNode remote = tool.has("outputSchema") ? tool.get("outputSchema") : JsonNodeFactory.instance.objectNode();
        if (!remote.isObject()) {
            throw failure("AGENT_MCP_TOOL_SCHEMA_INVALID");
        }
        ObjectNode output = JsonNodeFactory.instance.objectNode().put("type", "object");
        ObjectNode properties = output.putObject("properties");
        properties.putObject("content").put("type", "array");
        properties.putObject("isError").put("type", "boolean");
        properties.set("structuredContent", remote);
        return output;
    }

    private static ApplicationException failure(String code) {
        return new ApplicationException(ErrorType.CONFLICT, code, code);
    }
}
