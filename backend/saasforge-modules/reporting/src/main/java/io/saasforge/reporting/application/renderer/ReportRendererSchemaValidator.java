package io.saasforge.reporting.application.renderer;

import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ReportRendererSchemaValidator {

    public void validate(JsonNode schema, JsonNode config, List<ReportValidationIssue> issues) {
        Objects.requireNonNull(schema, "schema");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(issues, "issues");
        validate(schema, config, "presentation.rendererConfig", issues);
    }

    private void validate(JsonNode schema, JsonNode value, String location, List<ReportValidationIssue> issues) {
        if (!schema.isObject()) {
            issues.add(issue(location));
            return;
        }
        if (schema.has("type") && !matchesType(schema.get("type").asText(), value)) {
            issues.add(issue(location));
            return;
        }
        if (schema.has("enum") && !contains(schema.get("enum"), value)) {
            issues.add(issue(location));
        }
        if (!value.isObject()) {
            return;
        }
        JsonNode required = schema.get("required");
        if (required != null && required.isArray()) {
            for (JsonNode name : required) {
                if (!value.has(name.asText())) {
                    issues.add(issue(location + "." + name.asText()));
                }
            }
        }
        JsonNode properties = schema.get("properties");
        Iterator<Map.Entry<String, JsonNode>> fields = value.properties().iterator();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> field = fields.next();
            JsonNode propertySchema = properties != null && properties.isObject()
                    ? properties.get(field.getKey()) : null;
            if (propertySchema != null) {
                validate(propertySchema, field.getValue(), location + "." + field.getKey(), issues);
            } else if (schema.path("additionalProperties").isBoolean()
                    && !schema.path("additionalProperties").booleanValue()) {
                issues.add(issue(location + "." + field.getKey()));
            }
        }
    }

    private static boolean matchesType(String type, JsonNode value) {
        return switch (type) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "number" -> value.isNumber();
            case "integer" -> value.isIntegralNumber();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> false;
        };
    }

    private static boolean contains(JsonNode values, JsonNode value) {
        if (!values.isArray()) {
            return false;
        }
        for (JsonNode candidate : values) {
            if (candidate.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static ReportValidationIssue issue(String location) {
        return new ReportValidationIssue("REPORT_RENDERER_CONFIG_INVALID", "report renderer config is invalid",
                location, List.of());
    }
}
