package io.saasforge.agent.core.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Canonical member contracts shared by target installation and runtime publication checks. */
public final class AgentMcpMemberSchemas {
    public enum MemberType { TOOL, RESOURCE, RESOURCE_TEMPLATE, PROMPT }
    private AgentMcpMemberSchemas() { }

    public static JsonNode require(AgentMcpDiscoverySnapshot snapshot, MemberType type, String code) {
        JsonNode members = switch (type) {
            case TOOL -> snapshot.toolsPayload(); case RESOURCE -> snapshot.resourcesPayload();
            case RESOURCE_TEMPLATE -> snapshot.resourceTemplatesPayload(); case PROMPT -> snapshot.promptsPayload();
        };
        String field = switch (type) { case RESOURCE -> "uri"; case RESOURCE_TEMPLATE -> "uriTemplate"; default -> "name"; };
        JsonNode found = null;
        for (JsonNode member : members) {
            if (code.equals(member.path(field).asText())) {
                if (found != null) throw invalid();
                found = member;
            }
        }
        if (found == null) throw invalid();
        return found.deepCopy();
    }

    public static String schemaDigest(JsonNode member, MemberType type) {
        if (member == null || !member.isObject()) throw invalid();
        var schema = JsonNodeFactory.instance.objectNode();
        switch (type) {
            case TOOL -> {
                if (!member.path("inputSchema").isObject() || (member.has("outputSchema") && !member.get("outputSchema").isObject())) throw invalid();
                schema.set("inputSchema", member.get("inputSchema"));
                schema.set("outputSchema", member.has("outputSchema") ? member.get("outputSchema") : JsonNodeFactory.instance.objectNode());
            }
            case RESOURCE, RESOURCE_TEMPLATE -> {
                if (member.has("mimeType") && (!member.get("mimeType").isTextual() || member.get("mimeType").asText().isBlank())) throw invalid();
                schema.put("memberType", type.name());
                schema.set("mimeType", member.has("mimeType") ? member.get("mimeType") : JsonNodeFactory.instance.nullNode());
                if (type == MemberType.RESOURCE_TEMPLATE) {
                    AgentMcpResourceTemplates.validate(member.path("uriTemplate").asText());
                    schema.set("expansionContract", io.saasforge.agent.core.crypto.AgentCanonicalJson.nativeMapper()
                            .valueToTree(AgentMcpResourceTemplates.schemaExpressions(member.get("uriTemplate").asText())));
                }
            }
            case PROMPT -> {
                JsonNode arguments = member.has("arguments") ? member.get("arguments") : JsonNodeFactory.instance.arrayNode();
                if (!arguments.isArray() || arguments.size() > 32) throw invalid();
                Set<String> names = new HashSet<>();
                var normalized = schema.putArray("arguments");
                for (JsonNode argument : arguments) {
                    if (!argument.path("name").isTextual() || argument.path("name").asText().isBlank()
                            || !names.add(argument.path("name").asText())
                            || (argument.has("required") && !argument.get("required").isBoolean())) throw invalid();
                    normalized.addObject().put("name", argument.get("name").asText()).put("required", argument.path("required").asBoolean(false));
                }
            }
        }
        return AgentCanonicalJson.sha256Hex(schema);
    }
    /** Uses the same bounded declaration for portable binding, publication admission and runtime context reads. */
    public static void validateArguments(JsonNode descriptor, MemberType type, Map<String, String> arguments) {
        Objects.requireNonNull(arguments, "arguments");
        schemaDigest(descriptor, type);
        if (arguments.size() > 32 || arguments.entrySet().stream().anyMatch(entry -> entry.getKey().isBlank()
                || entry.getKey().length() > 200 || entry.getValue() == null || entry.getValue().length() > 8192)) throw invalid();
        switch (type) {
            case RESOURCE -> { if (!arguments.isEmpty()) throw invalid(); }
            case RESOURCE_TEMPLATE -> AgentMcpResourceTemplates.expand(descriptor.path("uriTemplate").asText(), arguments);
            case PROMPT -> {
                Set<String> declared = new HashSet<>();
                for (JsonNode parameter : descriptor.path("arguments")) {
                    String name = parameter.get("name").textValue();
                    declared.add(name);
                    if (parameter.path("required").asBoolean(false) && !arguments.containsKey(name)) throw invalid();
                }
                if (!declared.containsAll(arguments.keySet())) throw invalid();
            }
            case TOOL -> throw invalid();
        }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("AGENT_MCP_MEMBER_SCHEMA_INVALID"); }
}
