package io.saasforge.ledger.core;

import io.saasforge.ledger.core.LedgerModel.ResultRow;
import io.saasforge.ledger.core.LedgerModel.Snapshot;
import io.saasforge.ledger.core.LedgerModel.View;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class LedgerProjection {
    private LedgerProjection() { }
    static List<ReportRow> select(Snapshot snapshot, View view) {
        if (view.path().size() > snapshot.groupBy().size()) throw LedgerErrors.unavailable();
        return snapshot.rows().stream().filter(row -> {
            for (int i = 0; i < view.path().size(); i++) {
                if (!row.values().get(snapshot.groupBy().get(i)).equals(view.path().get(i))) return false;
            }
            return true;
        }).toList();
    }
    static List<ResultRow> rows(Snapshot snapshot, View view, List<ReportRow> selected, boolean traceable) {
        var result = new ArrayList<ResultRow>();
        if (view.path().size() == snapshot.groupBy().size()) {
            for (var row : selected) result.add(new ResultRow("r" + result.size(), row.values(),
                    metrics(snapshot.definition(), List.of(row)), false, traceable));
        } else {
            String field = snapshot.groupBy().get(view.path().size());
            var groups = new LinkedHashMap<ReportScalar, List<ReportRow>>();
            for (var row : selected) groups.computeIfAbsent(row.values().get(field), ignored -> new ArrayList<>()).add(row);
            groups.forEach((value, rows) -> result.add(new ResultRow("g" + result.size(), Map.of(field, value),
                    metrics(snapshot.definition(), rows), true, false)));
        }
        return List.copyOf(result);
    }
    static Map<String, ReportScalar> metrics(LedgerDefinition definition, List<ReportRow> rows) {
        var values = new LinkedHashMap<String, ReportScalar>();
        for (var metric : definition.metrics()) {
            if (metric.aggregate() == LedgerDefinition.Aggregate.COUNT) {
                values.put(metric.key(), ReportScalar.number(Integer.toString(rows.size())));
                continue;
            }
            // Mixed currencies/units have no scalar total. The caller sees NULL, never a misleading sum.
            boolean mixed = metric.unitDimensions().stream().anyMatch(unit ->
                    rows.stream().map(r -> r.values().get(unit)).distinct().count() > 1
                            || rows.stream().anyMatch(r -> r.values().get(unit) instanceof ReportScalar.NullValue));
            if (mixed) { values.put(metric.key(), ReportScalar.nullValue()); continue; }
            BigDecimal sum = BigDecimal.ZERO;
            for (var row : rows) if (row.values().get(metric.field()) instanceof ReportScalar.NumberValue number) sum = sum.add(number.value());
            values.put(metric.key(), new ReportScalar.NumberValue(sum));
        }
        return Map.copyOf(values);
    }
}
