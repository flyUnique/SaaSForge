package io.saasforge.agent.core.skill;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpResourceTemplates;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record AgentSkillExternalReference(
        Kind type, String connectionCode, String target, Map<String, String> arguments, boolean required) {
    public enum Kind { MCP_RESOURCE, MCP_RESOURCE_TEMPLATE, MCP_PROMPT }
    public static final int MAX_REFERENCES = 16;
    public static final int MAX_CONTEXT_BYTES = 65_536;

    public AgentSkillExternalReference {
        if (type == null || connectionCode == null || connectionCode.isBlank()
                || target == null || target.isBlank() || arguments == null) throw invalid();
        arguments = Map.copyOf(arguments);
    }

    public static List<AgentSkillExternalReference> parse(JsonNode refs) {
        if (refs == null || !refs.isArray() || refs.size() > MAX_REFERENCES) throw invalid();
        List<AgentSkillExternalReference> result = new ArrayList<>();
        for (JsonNode node : refs) {
            if (!node.isObject()) throw invalid();
            String type = text(node, "type", 32);
            Kind kind;
            try { kind = Kind.valueOf(type); } catch (IllegalArgumentException exception) { throw invalid(); }
            Set<String> fields = switch (kind) {
                case MCP_RESOURCE -> Set.of("type", "connectionCode", "uri", "required");
                case MCP_RESOURCE_TEMPLATE -> Set.of("type", "connectionCode", "uriTemplate", "arguments", "required");
                case MCP_PROMPT -> Set.of("type", "connectionCode", "name", "arguments", "required");
            };
            node.propertyNames().iterator().forEachRemaining(field -> { if (!fields.contains(field)) throw invalid(); });
            String connection = text(node, "connectionCode", 200);
            String target = text(node, switch (kind) {
                case MCP_RESOURCE -> "uri";
                case MCP_RESOURCE_TEMPLATE -> "uriTemplate";
                case MCP_PROMPT -> "name";
            }, 2048);
            if (kind == Kind.MCP_RESOURCE) {
                try { if (!URI.create(target).isAbsolute()) throw invalid(); }
                catch (IllegalArgumentException exception) { throw invalid(); }
            }
            if (node.has("required") && !node.get("required").isBoolean()) throw invalid();
            Map<String, String> arguments = new LinkedHashMap<>();
            if (node.has("arguments")) {
                JsonNode args = node.get("arguments");
                if (!args.isObject() || args.size() > 32) throw invalid();
                args.properties().forEach(entry -> {
                    if (entry.getKey().isBlank() || entry.getKey().length() > 200 || !entry.getValue().isTextual()
                            || entry.getValue().asText().length() > 8192) throw invalid();
                    arguments.put(entry.getKey(), entry.getValue().asText());
                });
            }
            if (kind == Kind.MCP_RESOURCE_TEMPLATE) {
                try { AgentMcpResourceTemplates.expand(target, arguments); }
                catch (RuntimeException exception) { throw invalid(); }
            }
            result.add(new AgentSkillExternalReference(kind, connection, target, arguments,
                    node.path("required").asBoolean(true)));
        }
        return List.copyOf(result);
    }

    private static String text(JsonNode node, String field, int limit) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank()
                || value.asText().length() > limit || !value.asText().equals(value.asText().trim())
                || value.asText().chars().anyMatch(Character::isISOControl)) throw invalid();
        return value.asText();
    }

    private static ApplicationException invalid() {
        return new ApplicationException(ErrorType.BAD_REQUEST,
                "AGENT_SKILL_RESOURCE_INVALID", "AGENT_SKILL_RESOURCE_INVALID");
    }
}
