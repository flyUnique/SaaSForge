package io.saasforge.notification.application;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.error.ErrorType;
import io.saasforge.event.catalog.EventFieldType;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;

public final class TemplateVariableSchemaParser {

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    public Map<String, TemplateVariableDefinition> parse(String variablesSchema) {
        if (variablesSchema == null) {
            throw invalidSchema("variables schema is invalid");
        }
        try {
            JsonNode root = JSON.readTree(variablesSchema);
            if (root == null || !root.isObject()) {
                throw invalidSchema("variables schema must be an object");
            }
            Map<String, TemplateVariableDefinition> definitions = new LinkedHashMap<>();
            Iterator<Entry<String, JsonNode>> variables = root.properties().iterator();
            while (variables.hasNext()) {
                Entry<String, JsonNode> variable = variables.next();
                String variableName = variable.getKey();
                if (variableName.isBlank()) {
                    throw invalidSchema("template variable name must not be blank");
                }
                definitions.put(variableName, parseVariable(variableName, variable.getValue()));
            }
            return Collections.unmodifiableMap(definitions);
        } catch (JacksonException exception) {
            throw invalidSchema("variables schema is invalid");
        }
    }

    private static TemplateVariableDefinition parseVariable(String variableName, JsonNode node) {
        if (node == null || !node.isObject()) {
            throw invalidSchema("template variable definition is invalid: " + variableName);
        }
        if (!node.has("type") || !node.has("required")) {
            throw invalidSchema("template variable definition is invalid: " + variableName);
        }
        JsonNode typeNode = node.get("type");
        JsonNode requiredNode = node.get("required");
        if (!typeNode.isTextual() || !requiredNode.isBoolean()) {
            throw invalidSchema("template variable definition is invalid: " + variableName);
        }
        EventFieldType fieldType;
        try {
            fieldType = EventFieldType.valueOf(typeNode.textValue().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw invalidSchema("template variable type is invalid: " + variableName);
        }
        return new TemplateVariableDefinition(variableName, fieldType, requiredNode.booleanValue());
    }

    private static NotificationException invalidSchema(String message) {
        return new NotificationException(
                ErrorType.BAD_REQUEST,
                "NOTIFICATION_TEMPLATE_SCHEMA_INVALID",
                message
        );
    }
}
