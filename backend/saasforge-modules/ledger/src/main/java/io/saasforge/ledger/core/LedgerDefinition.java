package io.saasforge.ledger.core;

import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportValueType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record LedgerDefinition(String appCode, String code, String version, String label, String sourceKey,
                               Long datasetVersionId, List<ReportColumn> columns, String rowKeyField,
                               List<String> dimensions, List<Metric> metrics,
                               Map<String, ReportValueType> parameters, SourceMapping sourceMapping) {
    public enum Aggregate { SUM, COUNT }
    public record Metric(String key, String label, Aggregate aggregate, String field, Set<String> unitDimensions) {
        public Metric {
            token(key); text(label, 128);
            Objects.requireNonNull(aggregate);
            unitDimensions = java.util.Collections.unmodifiableSet(new java.util.TreeSet<>(unitDimensions));
            if (aggregate == Aggregate.SUM) token(field);
            if (aggregate == Aggregate.COUNT && (field != null || !unitDimensions.isEmpty())) throw invalid();
        }
    }
    public record SourceMapping(String resolverKey, String objectType, String idField, String versionField) {
        public SourceMapping { token(resolverKey); token(objectType); token(idField); token(versionField); }
    }
    public LedgerDefinition {
        text(appCode, 64); token(code); text(version, 64); text(label, 128); token(sourceKey); token(rowKeyField);
        columns = List.copyOf(columns); dimensions = List.copyOf(dimensions); metrics = List.copyOf(metrics);
        parameters = Map.copyOf(parameters);
        if (columns.isEmpty() || columns.size() > 64 || dimensions.size() > 8 || metrics.size() > 32 || parameters.size() > 32) throw invalid();
        var names = new HashSet<String>();
        for (var column : columns) {
            if (!names.add(column.columnKey()) || !scalarType(column.valueType())) throw invalid();
        }
        if (type(columns, rowKeyField) != ReportValueType.TEXT) throw invalid();
        if (new HashSet<>(dimensions).size() != dimensions.size() || !names.containsAll(dimensions)) throw invalid();
        var metricNames = new HashSet<String>();
        for (var metric : metrics) {
            if (!metricNames.add(metric.key()) || !dimensions.containsAll(metric.unitDimensions())) throw invalid();
            if (metric.aggregate() == Aggregate.SUM && type(columns, metric.field()) != ReportValueType.NUMBER) throw invalid();
        }
        parameters.forEach((key, type) -> { token(key); if (!scalarType(type)) throw invalid(); });
        if (sourceMapping != null && (type(columns, sourceMapping.idField()) != ReportValueType.TEXT
                || type(columns, sourceMapping.versionField()) != ReportValueType.TEXT)) throw invalid();
        if (datasetVersionId != null && datasetVersionId <= 0) throw invalid();
    }
    public static boolean scalarType(ReportValueType type) {
        return type != null && Set.of(ReportValueType.TEXT, ReportValueType.NUMBER, ReportValueType.BOOLEAN,
                ReportValueType.DATE, ReportValueType.DATETIME).contains(type);
    }
    private static ReportValueType type(List<ReportColumn> columns, String key) {
        return columns.stream().filter(c -> c.columnKey().equals(key)).map(ReportColumn::valueType).findFirst().orElseThrow(LedgerDefinition::invalid);
    }
    public static void token(String value) {
        if (value == null || !value.matches("[a-z][a-z0-9_]{0,63}")) throw invalid();
    }
    public static void text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw invalid();
    }
    private static RuntimeException invalid() { return LedgerErrors.invalid("LEDGER_DEFINITION_INVALID"); }
}
