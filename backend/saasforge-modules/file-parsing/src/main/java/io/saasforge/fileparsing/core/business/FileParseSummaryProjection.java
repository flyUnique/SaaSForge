package io.saasforge.fileparsing.core.business;

import tools.jackson.core.JsonPointer;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Business-owned summary contract. Source paths are JSON Pointers to objects,
 * ordered by precedence. Keep declarations compatible for existing handler codes.
 * Field selection authorizes projection; it does not redact values.
 */
public record FileParseSummaryProjection(
        List<String> fields,
        List<String> sourcePaths,
        List<FileParseSummaryColumn> columns
) {
    public FileParseSummaryProjection {
        fields = List.copyOf(Objects.requireNonNull(fields, "fields must not be null"));
        sourcePaths = List.copyOf(Objects.requireNonNull(sourcePaths, "sourcePaths must not be null"));
        columns = List.copyOf(Objects.requireNonNull(columns, "columns must not be null"));
        for (String field : fields) {
            FileParseSafeSummaryContributor.requireSafeKey(field);
        }
        sourcePaths.forEach(JsonPointer::compile);
        if (new HashSet<>(fields).size() != fields.size()
                || columns.stream().map(FileParseSummaryColumn::key).distinct().count() != columns.size()) {
            throw new IllegalArgumentException("summary fields and column keys must be unique");
        }
    }

    public static FileParseSummaryProjection empty() {
        return new FileParseSummaryProjection(List.of(), List.of(), List.of());
    }

    public Map<String, Object> project(JsonNode candidate) {
        Map<String, Object> summary = new LinkedHashMap<>();
        if (candidate == null || !candidate.isObject()) {
            return Map.of();
        }
        for (String path : sourcePaths) {
            JsonNode source = candidate.at(path);
            if (!source.isObject()) {
                continue;
            }
            for (String field : fields) {
                Object value = summaryValue(field, source.get(field));
                if (value != null) {
                    summary.putIfAbsent(field, value);
                }
            }
        }
        return Map.copyOf(summary);
    }

    private static Object summaryValue(String field, JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isTextual()) {
            String text = value.asText().trim();
            return text.isEmpty() ? null : text;
        }
        if (value.isBoolean()) {
            return value.asBoolean();
        }
        if (value.isIntegralNumber()) {
            return field.endsWith("Id") ? value.asText() : value.asLong();
        }
        if (value.isFloatingPointNumber() || value.isBigDecimal()) {
            return value.decimalValue();
        }
        if (!value.isArray()) {
            return null;
        }
        List<Object> values = new ArrayList<>();
        value.forEach(item -> {
            Object safeItem = summaryValue(field, item);
            if (safeItem != null) {
                values.add(safeItem);
            }
        });
        return values.isEmpty() ? null : List.copyOf(values);
    }
}
