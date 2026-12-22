package io.saasforge.agent.port.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import java.util.Objects;

public record AgentMcpDiscoveryResult(JsonNode tools, JsonNode resources, JsonNode prompts,
                                      JsonNode resourceTemplates, String failureCode) {
    public AgentMcpDiscoveryResult {
        tools = Objects.requireNonNull(tools).deepCopy();
        resources = Objects.requireNonNull(resources).deepCopy();
        prompts = Objects.requireNonNull(prompts).deepCopy();
        resourceTemplates = Objects.requireNonNull(resourceTemplates).deepCopy();
        if (!tools.isArray() || !resources.isArray() || !prompts.isArray() || !resourceTemplates.isArray()) {
            throw new IllegalArgumentException("discovery requires arrays");
        }
    }
    public AgentMcpDiscoveryResult(JsonNode tools, JsonNode resources, JsonNode prompts, String failureCode) {
        this(tools, resources, prompts, JsonNodeFactory.instance.arrayNode(), failureCode);
    }
    @Override public JsonNode tools() { return tools.deepCopy(); }
    @Override public JsonNode resources() { return resources.deepCopy(); }
    @Override public JsonNode prompts() { return prompts.deepCopy(); }
    @Override public JsonNode resourceTemplates() { return resourceTemplates.deepCopy(); }
}
