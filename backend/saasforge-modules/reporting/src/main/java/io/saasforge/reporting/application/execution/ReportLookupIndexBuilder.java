package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.execution.ReportLookupIndex;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.LinkedHashMap;
import java.util.Objects;

public final class ReportLookupIndexBuilder {
    public ReportLookupIndex build(ReportTable table, String keyField, String valueField) {
        return build(table, keyField, valueField, () -> { });
    }

    public ReportLookupIndex build(ReportTable table, String keyField, String valueField,
                                   ReportCancellationProbe cancellationProbe) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(cancellationProbe, "cancellationProbe");
        LinkedHashMap<ReportScalar, ReportScalar> result = new LinkedHashMap<>();
        check(cancellationProbe);
        for (int index = 0; index < table.rows().size(); index++) {
            ReportRow row = table.rows().get(index);
            ReportScalar key = value(row, keyField); if (key instanceof ReportScalar.NullValue) throw new ReportExecutionFailure("REPORT_LOOKUP_NULL_KEY", "lookup key must not be NULL");
            if (result.putIfAbsent(key, value(row, valueField)) != null) throw new ReportExecutionFailure("REPORT_LOOKUP_DUPLICATE_KEY", "duplicate lookup key: " + key);
            if ((index + 1) % 256 == 0) {
                check(cancellationProbe);
            }
        }
        return new ReportLookupIndex(result);
    }
    private static ReportScalar value(ReportRow row, String field) { ReportScalar value = row.values().get(field); if (value == null) throw new ReportExecutionFailure("REPORT_LOOKUP_FIELD_MISSING", "missing lookup field: " + field); return value; }
    private static void check(ReportCancellationProbe cancellationProbe) {
        try {
            cancellationProbe.checkCancelled();
        } catch (ReportExecutionFailure failure) {
            throw failure;
        } catch (RuntimeException exception) {
            throw new ReportExecutionFailure("REPORT_EXECUTION_CANCELLED", exception.getMessage(), exception);
        }
    }
}
