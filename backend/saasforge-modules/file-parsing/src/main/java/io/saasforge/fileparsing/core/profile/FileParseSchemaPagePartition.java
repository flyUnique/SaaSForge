package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.fileparsing.core.stage.FileParseOutputValidationException;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Binds and verifies schema-declared physical page partitions against the actual preprocess artifacts. */
public final class FileParseSchemaPagePartition {

    public static final String PAGE_PARTITION_FIELD = "x-file-parse-page-partition-field";
    private static final String ERROR_CODE = "FILE_PARSE_AI_OUTPUT_INVALID_PAGE_PARTITION";

    private FileParseSchemaPagePartition() {
    }

    public static JsonNode bind(JsonNode schema, int pageCount) {
        Objects.requireNonNull(schema, "schema must not be null");
        requirePageCount(pageCount);
        return bindNode(schema, pageCount, "#");
    }

    public static void validate(JsonNode output, JsonNode schema, int pageCount) {
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(schema, "schema must not be null");
        requirePageCount(pageCount);
        validateNode(output, schema, pageCount, "#");
    }

    public static SanitizedOutput sanitize(JsonNode output, JsonNode schema, int pageCount) {
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(schema, "schema must not be null");
        requirePageCount(pageCount);
        JsonNode sanitized = output.deepCopy();
        boolean changed = sanitizeNode(sanitized, schema, pageCount);
        return new SanitizedOutput(sanitized, changed);
    }

    private static JsonNode bindNode(JsonNode schema, int pageCount, String schemaPath) {
        if (!schema.isObject()) {
            return schema.deepCopy();
        }
        ObjectNode bound = (ObjectNode) schema.deepCopy();
        if (schema.path("properties").isObject()) {
            ObjectNode properties = bound.withObject("/properties");
            schema.path("properties").properties().forEach(field -> properties.set(
                    field.getKey(),
                    bindNode(field.getValue(), pageCount, schemaPath + "/properties/" + field.getKey())
            ));
        }
        if (schema.has("items")) {
            bound.set("items", bindNode(schema.get("items"), pageCount, schemaPath + "/items"));
        }
        if (schema.has(PAGE_PARTITION_FIELD)) {
            PartitionSchema partition = requirePartitionSchema(schema, schemaPath);
            bound.remove(PAGE_PARTITION_FIELD);
            ObjectNode pages = (ObjectNode) bound.path("items").path("properties").path(partition.field());
            String existingDescription = pages.path("description").asText("").trim();
            String physicalPageRule = "Use each physical page exactly once; valid page numbers are 1 through "
                    + pageCount + ".";
            pages.put("description", existingDescription.isEmpty()
                    ? physicalPageRule
                    : existingDescription + " " + physicalPageRule);
        }
        return bound;
    }

    private static boolean sanitizeNode(JsonNode value, JsonNode schema, int pageCount) {
        boolean changed = false;
        if (value.isObject() && schema.path("properties").isObject()) {
            ObjectNode object = (ObjectNode) value;
            var fields = schema.path("properties").properties().iterator();
            while (fields.hasNext()) {
                var field = fields.next();
                if (!object.has(field.getKey())) {
                    continue;
                }
                if (field.getValue().has(PAGE_PARTITION_FIELD)) {
                    try {
                        validatePartition(
                                object.get(field.getKey()),
                                requirePartitionSchema(field.getValue(), "#/properties/" + field.getKey()),
                                pageCount,
                                "#/properties/" + field.getKey()
                        );
                    } catch (FileParseOutputValidationException ignored) {
                        object.remove(field.getKey());
                        changed = true;
                    }
                } else {
                    changed |= sanitizeNode(object.get(field.getKey()), field.getValue(), pageCount);
                }
            }
        }
        if (value.isArray() && schema.has("items")) {
            for (JsonNode item : value) {
                changed |= sanitizeNode(item, schema.get("items"), pageCount);
            }
        }
        return changed;
    }

    private static void validateNode(JsonNode value, JsonNode schema, int pageCount, String schemaPath) {
        if (!schema.isObject()) {
            return;
        }
        if (schema.has(PAGE_PARTITION_FIELD)) {
            validatePartition(value, requirePartitionSchema(schema, schemaPath), pageCount, schemaPath);
            return;
        }
        if (value.isObject() && schema.path("properties").isObject()) {
            schema.path("properties").properties().forEach(field -> {
                if (value.has(field.getKey())) {
                    validateNode(
                            value.get(field.getKey()),
                            field.getValue(),
                            pageCount,
                            schemaPath + "/properties/" + field.getKey()
                    );
                }
            });
        }
        if (value.isArray() && schema.has("items")) {
            for (JsonNode item : value) {
                validateNode(item, schema.get("items"), pageCount, schemaPath + "/items");
            }
        }
    }

    private static void validatePartition(
            JsonNode value,
            PartitionSchema partition,
            int pageCount,
            String schemaPath
    ) {
        if (!value.isArray() || value.isEmpty()) {
            throw invalid(schemaPath);
        }
        Set<Integer> assignedPages = new HashSet<>();
        for (JsonNode group : value) {
            JsonNode pages = group.path(partition.field());
            if (!pages.isArray() || pages.isEmpty()) {
                throw invalid(schemaPath);
            }
            for (JsonNode page : pages) {
                if (!page.isIntegralNumber()) {
                    throw invalid(schemaPath);
                }
                int pageNumber = page.intValue();
                if (pageNumber < 1 || pageNumber > pageCount || !assignedPages.add(pageNumber)) {
                    throw invalid(schemaPath);
                }
            }
        }
        if (assignedPages.size() != pageCount) {
            throw invalid(schemaPath);
        }
    }

    private static PartitionSchema requirePartitionSchema(JsonNode schema, String schemaPath) {
        JsonNode field = schema.get(PAGE_PARTITION_FIELD);
        if (field == null || !field.isTextual() || field.asText().isBlank()) {
            throw new IllegalArgumentException(schemaPath + " page partition field must be non-blank text");
        }
        String fieldName = field.asText();
        JsonNode pages = schema.path("items").path("properties").path(fieldName);
        if (!isType(schema, "array")
                || !isType(schema.path("items"), "object")
                || !isType(pages, "array")
                || !isType(pages.path("items"), "integer")) {
            throw new IllegalArgumentException(schemaPath + " page partition field " + fieldName
                    + " must be an integer array on each object item");
        }
        return new PartitionSchema(fieldName);
    }

    private static boolean isType(JsonNode schema, String expected) {
        JsonNode type = schema.path("type");
        if (type.isTextual()) {
            return expected.equals(type.asText());
        }
        if (type.isArray()) {
            for (JsonNode option : type) {
                if (option.isTextual() && expected.equals(option.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void requirePageCount(int pageCount) {
        if (pageCount <= 0) {
            throw new IllegalArgumentException("pageCount must be positive");
        }
    }

    private static FileParseOutputValidationException invalid(String schemaPath) {
        return new FileParseOutputValidationException(
                ERROR_CODE,
                List.of(Map.of("schemaPath", schemaPath, "keyword", PAGE_PARTITION_FIELD))
        );
    }

    private record PartitionSchema(String field) {
    }

    public record SanitizedOutput(JsonNode output, boolean changed) {

        public SanitizedOutput {
            Objects.requireNonNull(output, "output must not be null");
        }
    }
}
