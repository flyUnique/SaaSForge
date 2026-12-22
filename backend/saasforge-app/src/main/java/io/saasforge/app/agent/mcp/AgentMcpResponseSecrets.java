package io.saasforge.app.agent.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Detects exact material sent on this wire operation. Keep the detector within the dispatch callback. */
final class AgentMcpResponseSecrets {
    private static final String BEARER_PREFIX = "Bearer ";
    private static final Set<String> CAPABILITIES = Set.of("tools", "resources", "prompts");
    private static final Set<String> TOOL_FIELDS = Set.of(
            "name", "title", "description", "inputSchema", "outputSchema", "annotations", "_meta");
    private static final Set<String> RESOURCE_FIELDS = Set.of(
            "uri", "name", "title", "description", "mimeType", "size", "annotations", "_meta");
    private static final Set<String> RESOURCE_TEMPLATE_FIELDS = Set.of(
            "uriTemplate", "name", "title", "description", "mimeType", "annotations", "_meta");
    private static final Set<String> PROMPT_FIELDS = Set.of("name", "title", "description", "arguments", "_meta");
    private static final Set<String> PROMPT_ARGUMENT_FIELDS = Set.of("name", "description", "required");
    private static final Set<String> RESOURCE_CONTENT_FIELDS = Set.of("uri", "mimeType", "text", "blob", "_meta");
    private static final Set<String> CONTENT_METADATA = Set.of("annotations", "_meta");
    private final Pattern values;
    private final String replacement;

    AgentMcpResponseSecrets(Map<String, String> authentication) {
        var secrets = authentication.values().stream()
                .flatMap(value -> Stream.of(value, value.strip()))
                .flatMap(value -> value.startsWith(BEARER_PREFIX)
                        ? Stream.of(value, value.substring(BEARER_PREFIX.length()).strip()) : Stream.of(value))
                .filter(value -> !value.isEmpty())
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        values = secrets.isEmpty() ? null : Pattern.compile(secrets.stream().map(Pattern::quote)
                .collect(Collectors.joining("|")));
        // An inserted marker cannot complete another secret across the replacement boundary.
        replacement = Stream.of("█", "■", "▒").filter(marker -> secrets.stream().noneMatch(secret -> secret.contains(marker)))
                .findFirst().orElse("");
    }

    boolean contains(String value) {
        return values != null && value != null && values.matcher(value).find();
    }

    JsonNode filterResult(String method, JsonNode result) {
        if (values == null) return result;
        return switch (method) {
            case "initialize" -> fields(result, Set.of("protocolVersion", "capabilities"), (name, value) -> switch (name) {
                case "protocolVersion" -> fixedText(value, Set.of(StreamableHttpAgentMcpClient.PROTOCOL_VERSION));
                case "capabilities" -> fields(value, CAPABILITIES, (kind, details) -> filter(details));
                default -> throw new IllegalStateException();
            });
            case "tools/list" -> directory(result, "tools", this::tool);
            case "resources/list" -> directory(result, "resources", value -> fields(value, RESOURCE_FIELDS));
            case "resources/templates/list" -> directory(result, "resourceTemplates",
                    value -> fields(value, RESOURCE_TEMPLATE_FIELDS));
            case "prompts/list" -> directory(result, "prompts", this::prompt);
            case "tools/call" -> fields(result, Set.of("content", "structuredContent", "isError"), (name, value) -> switch (name) {
                case "content" -> items(value, this::contentBlock);
                case "isError" -> fixedBoolean(value);
                default -> filter(value);
            });
            case "resources/read" -> fields(result, Set.of("contents"), (name, value) -> items(value, this::resourceContent));
            case "prompts/get" -> fields(result, Set.of("description", "messages"), (name, value) ->
                    "messages".equals(name) ? items(value, this::promptMessage) : filter(value));
            default -> filter(result);
        };
    }

    private JsonNode directory(JsonNode result, String memberField, UnaryOperator<JsonNode> member) {
        return fields(result, Set.of(memberField, "nextCursor"), (name, value) -> {
            if (memberField.equals(name)) return items(value, member);
            // An opaque cursor may only be used unchanged and never carries an auth echo forward.
            if (value.isTextual() && contains(value.textValue())) {
                throw new AgentMcpClientException("MCP_PAGINATION_INVALID");
            }
            return value.isNull() ? value : filter(value);
        });
    }

    private JsonNode tool(JsonNode tool) {
        return fields(tool, TOOL_FIELDS, (name, value) -> {
            JsonNode safe = filter(value);
            if (("inputSchema".equals(name) || "outputSchema".equals(name)) && !safe.equals(value)) {
                // Redacting a schema property, enum or constraint would change the published tool contract.
                throw new AgentMcpClientException("MCP_DISCOVERY_CREDENTIAL_ECHO");
            }
            return safe;
        });
    }

    private JsonNode prompt(JsonNode prompt) {
        return fields(prompt, PROMPT_FIELDS, (name, value) -> "arguments".equals(name)
                ? items(value, argument -> fields(argument, PROMPT_ARGUMENT_FIELDS,
                        (field, entry) -> "required".equals(field) ? fixedBoolean(entry) : filter(entry)))
                : filter(value));
    }

    private JsonNode promptMessage(JsonNode message) {
        return fields(message, Set.of("role", "content"), (name, value) -> "role".equals(name)
                ? fixedText(value, Set.of("user", "assistant")) : contentBlock(value));
    }

    private JsonNode contentBlock(JsonNode block) {
        var discriminator = block.path("type");
        if (!discriminator.isTextual()) return filter(block);
        Set<String> fields = switch (discriminator.textValue()) {
            case "text" -> Set.of("type", "text");
            case "image", "audio" -> Set.of("type", "mimeType", "data");
            case "resource" -> Set.of("type", "resource");
            case "resource_link" -> Set.of("type", "uri", "name", "title", "description", "mimeType", "size");
            default -> Set.of();
        };
        if (fields.isEmpty()) return filter(block);
        return object(block, (name, value) -> {
            if (CONTENT_METADATA.contains(name)) return filter(value);
            if (!fields.contains(name)) return dynamicField(block, name, value);
            return switch (name) {
                case "type" -> discriminator;
                case "data" -> attachment(value);
                case "resource" -> resourceContent(value);
                default -> filter(value);
            };
        });
    }

    private JsonNode resourceContent(JsonNode resource) {
        return fields(resource, RESOURCE_CONTENT_FIELDS,
                (name, value) -> "blob".equals(name) ? attachment(value) : filter(value));
    }

    private JsonNode fixedText(JsonNode node, Set<String> allowed) {
        return node.isTextual() && allowed.contains(node.textValue()) ? node : filter(node);
    }

    private JsonNode fixedBoolean(JsonNode node) {
        return node.isBoolean() ? node : filter(node);
    }

    private JsonNode fields(JsonNode node, Set<String> fixedFields) {
        return fields(node, fixedFields, (name, value) -> filter(value));
    }

    private JsonNode fields(JsonNode node, Set<String> fixedFields, BiFunction<String, JsonNode, JsonNode> fixedField) {
        return node.isObject() ? object(node, (name, value) -> fixedFields.contains(name)
                ? fixedField.apply(name, value) : dynamicField(node, name, value)) : filter(node);
    }

    private JsonNode dynamicField(JsonNode parent, String name, JsonNode value) {
        if (contains(name)) return null;
        if ("blob".equals(name)) return attachment(value);
        if ("data".equals(name)) {
            String type = parent.path("type").textValue();
            if ("image".equals(type) || "audio".equals(type)) return attachment(value);
        }
        return filter(value);
    }

    private static JsonNode object(JsonNode node, BiFunction<String, JsonNode, JsonNode> field) {
        var output = JsonNodeFactory.instance.objectNode();
        for (var entry : node.properties()) {
            JsonNode filtered = field.apply(entry.getKey(), entry.getValue());
            if (filtered != null) output.set(entry.getKey(), filtered);
        }
        return output;
    }

    private JsonNode items(JsonNode node, UnaryOperator<JsonNode> item) {
        if (!node.isArray()) return filter(node);
        var output = JsonNodeFactory.instance.arrayNode();
        for (JsonNode child : node) output.add(item.apply(child));
        return output;
    }

    private JsonNode filter(JsonNode node) {
        if (node.isObject()) return object(node, (name, value) -> dynamicField(node, name, value));
        if (node.isArray()) return items(node, this::filter);
        if (!node.isTextual()) {
            return contains(node.toString()) ? JsonNodeFactory.instance.stringNode(replacement) : node;
        }
        var matches = values.matcher(node.textValue());
        if (!matches.find()) return node;
        String filtered = replacement.isEmpty() ? "" : matches.replaceAll(Matcher.quoteReplacement(replacement));
        return JsonNodeFactory.instance.stringNode(filtered);
    }

    private JsonNode attachment(JsonNode data) {
        if (data.isTextual()) {
            try {
                byte[] bytes = Base64.getDecoder().decode(data.textValue());
                if (contains(data.textValue()) || contains(new String(bytes, StandardCharsets.UTF_8))) return null;
            } catch (IllegalArgumentException invalidBase64) {
                // The protocol's content decoder handles invalid attachment data.
            }
        }
        return filter(data);
    }
}
