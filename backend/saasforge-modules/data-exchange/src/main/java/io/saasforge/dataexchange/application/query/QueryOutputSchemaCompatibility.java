package io.saasforge.dataexchange.application.query;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.SqlInferredOutputColumn;

import java.util.List;

public final class QueryOutputSchemaCompatibility {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    private QueryOutputSchemaCompatibility() {
    }

    public static boolean matches(String declaredSchema, List<SqlInferredOutputColumn> inferred) {
        if (inferred == null || inferred.isEmpty()) {
            return false;
        }
        try {
            JsonNode declared = OBJECT_MAPPER.readTree(declaredSchema);
            if (!declared.isArray() || declared.size() != inferred.size()) {
                return false;
            }
            for (int index = 0; index < inferred.size(); index++) {
                JsonNode column = declared.get(index);
                SqlInferredOutputColumn actual = inferred.get(index);
                String actualType = schemaType(actual.type());
                String expectedType = column.path("type").asText();
                if (!column.path("name").asText().equals(actual.name())
                        || actualType == null
                        || !(expectedType.equals(actualType)
                        || ("number".equals(expectedType) && "integer".equals(actualType)))) {
                    return false;
                }
                // Sensitivity is authored policy, not JDBC metadata; the original schema remains sealed unchanged.
            }
            return true;
        } catch (JacksonException exception) {
            return false;
        }
    }

    private static String schemaType(String inferredType) {
        return switch (inferredType) {
            case "STRING" -> "string";
            case "INTEGER", "LONG" -> "integer";
            case "DECIMAL", "NUMBER" -> "number";
            case "BOOLEAN" -> "boolean";
            case "DATE" -> "date";
            case "TIME" -> "time";
            case "DATETIME" -> "datetime";
            case "BINARY" -> "binary";
            case "JSON" -> "json";
            default -> null;
        };
    }
}
