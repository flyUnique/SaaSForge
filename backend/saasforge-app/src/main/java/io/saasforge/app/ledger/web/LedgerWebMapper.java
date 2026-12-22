package io.saasforge.app.ledger.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerErrors;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.reporting.domain.formula.ReportScalar;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class LedgerWebMapper {
    private LedgerWebMapper() { }
    public record Value(String type, String value) { }
    public record Column(String key, String label, String type) { }
    public record Parameter(String key, String type) { }
    public record Definition(String code, String version, String label, List<Column> columns, List<String> dimensions,
                             List<LedgerDefinition.Metric> metrics, List<Parameter> parameters) { }
    public record Row(String key, Map<String, Value> values, Map<String, Value> metrics, boolean drillable, boolean traceable) { }
    public record Page(String viewId, String snapshotId, Definition definition, List<String> groupBy,
                       List<Value> path, List<Row> rows, Map<String, Value> totals, String total,
                       int pageNo, int pageSize, Instant refreshedAt, Instant expiresAt) { }
    public record Query(String version, Map<String, ReportScalar> parameters, List<String> groupBy, String idempotencyKey) { }

    public static Definition definition(LedgerDefinition source) {
        return new Definition(source.code(), source.version(), source.label(),
                source.columns().stream().map(c -> new Column(c.columnKey(), c.columnKey(), c.valueType().name())).toList(),
                source.dimensions(), source.metrics(), source.parameters().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(e -> new Parameter(e.getKey(), e.getValue().name())).toList());
    }
    public static Page page(LedgerModel.Page source) {
        return new Page(source.viewId().toString(), source.snapshotId().toString(), definition(source.definition()), source.groupBy(),
                source.path().stream().map(LedgerWebMapper::value).toList(),
                source.rows().stream().map(r -> new Row(r.key(), values(r.values()), values(r.metrics()), r.drillable(), r.traceable())).toList(),
                values(source.totals()), Long.toString(source.total()), source.pageNo(), source.pageSize(), source.refreshedAt(), source.expiresAt());
    }
    private static Map<String, Value> values(Map<String, ReportScalar> values) {
        var result = new LinkedHashMap<String, Value>();
        values.forEach((key, scalar) -> result.put(key, value(scalar))); return result;
    }
    private static Value value(ReportScalar scalar) {
        String text = switch (scalar) {
            case ReportScalar.NullValue ignored -> null;
            case ReportScalar.NumberValue number -> number.value().toPlainString();
            case ReportScalar.TextValue textValue -> textValue.value();
            case ReportScalar.BooleanValue bool -> bool.value().toString();
            case ReportScalar.DateValue date -> date.value().toString();
            case ReportScalar.DateTimeValue datetime -> datetime.value().toString();
            default -> throw LedgerErrors.invalid("LEDGER_SOURCE_INVALID");
        };
        return new Value(scalar.type().name(), text);
    }
    public static Query query(JsonNode root) {
        exact(root, Set.of("version", "parameters", "groupBy", "idempotencyKey"));
        if (root.size() != 4 || !root.path("parameters").isObject() || root.path("parameters").size() > 32
                || !root.path("groupBy").isArray() || root.path("groupBy").size() > 8) throw invalid();
        var parameters = new LinkedHashMap<String, ReportScalar>();
        root.path("parameters").properties().iterator().forEachRemaining(e -> parameters.put(e.getKey(), scalar(e.getValue())));
        var groups = new ArrayList<String>();
        root.path("groupBy").forEach(node -> groups.add(text(node, 64)));
        return new Query(text(root.path("version"), 64), Map.copyOf(parameters), List.copyOf(groups),
                text(root.path("idempotencyKey"), 128));
    }
    public static String rowKey(JsonNode root) {
        exact(root, Set.of("rowKey")); return text(root.path("rowKey"), 64);
    }
    private static ReportScalar scalar(JsonNode node) {
        exact(node, Set.of("type", "value"));
        String type = text(node.path("type"), 16);
        if ("NULL".equals(type)) {
            if (node.hasNonNull("value")) throw invalid();
            return ReportScalar.nullValue();
        }
        String value = textAllowEmpty(node.path("value"), 16384);
        try {
            return switch (type) {
                case "TEXT" -> ReportScalar.text(value);
                case "NUMBER" -> { if (value.length() > 256) throw invalid(); yield ReportScalar.number(value); }
                case "BOOLEAN" -> {
                    if (!Set.of("true", "false").contains(value)) throw invalid();
                    yield ReportScalar.bool(Boolean.parseBoolean(value));
                }
                case "DATE" -> ReportScalar.date(value);
                case "DATETIME" -> ReportScalar.dateTime(value);
                default -> throw invalid();
            };
        } catch (IllegalArgumentException | java.time.DateTimeException exception) { throw invalid(); }
    }
    private static void exact(JsonNode node, Set<String> allowed) {
        if (node == null || !node.isObject()) throw invalid();
        node.propertyNames().iterator().forEachRemaining(key -> { if (!allowed.contains(key)) throw invalid(); });
    }
    private static String text(JsonNode node, int maximum) {
        String text = textAllowEmpty(node, maximum); if (text.isBlank()) throw invalid(); return text;
    }
    private static String textAllowEmpty(JsonNode node, int maximum) {
        if (!node.isTextual() || node.textValue().length() > maximum) throw invalid(); return node.textValue();
    }
    private static RuntimeException invalid() { return LedgerErrors.invalid("LEDGER_QUERY_INVALID"); }
}
