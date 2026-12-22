package io.saasforge.agent.application.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.application.runtime.McpCapabilityExecutor;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import java.util.Set;

/** Current full native MCP schema and immutable discovery binding, shared by source and deployment admission. */
public final class AgentMcpCapabilitySchemas {
    private AgentMcpCapabilitySchemas() { }
    public record Binding(String connectionCode, Long connectionId, long connectionVersionNo,
            Long snapshotId, String schemaDigest, String toolName, String toolSchemaDigest) { }
    public static Binding binding(AgentCapabilitySpecification specification) {
        var node = specification.inputSchema().path(McpCapabilityExecutor.CONFIG_EXTENSION);
        var names = new java.util.HashSet<String>(); node.propertyNames().iterator().forEachRemaining(names::add);
        if (!node.isObject() || !names.equals(Set.of("connectionCode", "connectionId", "connectionVersionNo", "snapshotId", "schemaDigest", "toolName", "toolSchemaDigest"))
                || !node.path("connectionVersionNo").isIntegralNumber() || !node.path("connectionVersionNo").canConvertToLong()
                || node.path("connectionVersionNo").longValue() < 0) throw changed();
        return new Binding(text(node, "connectionCode"), id(node, "connectionId"), node.path("connectionVersionNo").longValue(), id(node, "snapshotId"),
                digest(node, "schemaDigest"), text(node, "toolName"), digest(node, "toolSchemaDigest"));
    }
    public static JsonNode verify(AgentCapabilitySpecification specification, AgentMcpDiscoverySnapshot snapshot) {
        var binding = binding(specification);
        if (!snapshot.id().equals(binding.snapshotId()) || !snapshot.connectionId().equals(binding.connectionId())
                || snapshot.discoveryStatus() != AgentMcpDiscoveryStatus.SUCCEEDED
                || snapshot.connectionVersionNo() == null || snapshot.connectionVersionNo() != binding.connectionVersionNo()
                || !snapshot.schemaDigest().equals(binding.schemaDigest())
                || !snapshot.schemaDigest().equals(AgentMcpDiscoverySnapshot.schemaDigest(snapshot.toolsPayload(), snapshot.resourcesPayload(), snapshot.promptsPayload(), snapshot.resourceTemplatesPayload()))) throw changed();
        var tool = AgentMcpToolSchemas.tool(snapshot.toolsPayload(), binding.toolName());
        if (!tool.path("inputSchema").isObject() || !AgentMcpToolSchemas.toolSchemaDigest(tool).equals(binding.toolSchemaDigest())) throw changed();
        var expected = (ObjectNode) tool.path("inputSchema").deepCopy(); expected.set(McpCapabilityExecutor.CONFIG_EXTENSION, specification.inputSchema().get(McpCapabilityExecutor.CONFIG_EXTENSION));
        if (!expected.equals(specification.inputSchema()) || !AgentMcpToolSchemas.outputSchema(tool).equals(specification.outputSchema())) throw changed();
        return tool.deepCopy();
    }
    public static ObjectNode input(AgentMcpConnection connection, AgentMcpDiscoverySnapshot snapshot, JsonNode tool, String toolName) {
        if (!connection.scope().equals(snapshot.scope()) || !connection.id().equals(snapshot.connectionId())
                || snapshot.connectionVersionNo() == null || connection.versionNo() != snapshot.connectionVersionNo() || !tool.path("inputSchema").isObject()) throw changed();
        var input = (ObjectNode) tool.path("inputSchema").deepCopy();
        var binding = JsonNodeFactory.instance.objectNode().put("connectionCode", connection.code()).put("connectionId", connection.id().toString())
                .put("connectionVersionNo", connection.versionNo()).put("snapshotId", snapshot.id().toString()).put("schemaDigest", snapshot.schemaDigest())
                .put("toolName", toolName).put("toolSchemaDigest", AgentMcpToolSchemas.toolSchemaDigest(tool));
        input.set(McpCapabilityExecutor.CONFIG_EXTENSION, binding);
        return input;
    }
    private static String text(JsonNode node, String field) {
        if (!node.path(field).isTextual() || node.path(field).textValue().isBlank() || node.path(field).textValue().length() > 256) throw changed();
        return node.path(field).textValue();
    }
    private static Long id(JsonNode node, String field) {
        var value = text(node, field);
        try { if (!value.matches("[1-9][0-9]{0,18}")) throw changed(); return Long.valueOf(value); }
        catch (NumberFormatException invalid) { throw changed(); }
    }
    private static String digest(JsonNode node, String field) {
        var value = text(node, field); if (!value.matches("[0-9a-f]{64}")) throw changed(); return value;
    }
    private static IllegalStateException changed() { return new IllegalStateException("AGENT_MCP_DEPLOYMENT_CHANGED"); }
}
