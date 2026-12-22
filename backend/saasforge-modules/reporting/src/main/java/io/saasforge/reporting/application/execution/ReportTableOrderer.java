package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportSortDirection;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class ReportTableOrderer {
    public ReportTable order(ReportTable table, List<ReportDatasetOrder> orders, boolean terminalKeyUnique) {
        return order(table, orders, terminalKeyUnique, () -> { });
    }

    public ReportTable order(ReportTable table, List<ReportDatasetOrder> orders, boolean terminalKeyUnique,
                             ReportCancellationProbe cancellationProbe) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(orders, "orders");
        Objects.requireNonNull(cancellationProbe, "cancellationProbe");
        if (orders.isEmpty()) return table;
        List<ReportRow> rows = new ArrayList<>(table.rows());
        checkRows(rows, cancellationProbe);
        Comparator<ReportRow> comparator = comparator(orders, cancellationProbe);
        rows.sort(comparator);
        if (terminalKeyUnique) {
            check(cancellationProbe);
            for (int index = 1; index < rows.size(); index++) {
                if (comparator.compare(rows.get(index - 1), rows.get(index)) == 0) {
                    throw new ReportExecutionFailure("REPORT_DATASET_NON_UNIQUE_ORDER",
                            "duplicate complete dataset sort key");
                }
                if (index % 256 == 0) {
                    check(cancellationProbe);
                }
            }
        }
        return new ReportTable(table.columns(), rows);
    }
    private static void checkRows(List<ReportRow> rows, ReportCancellationProbe cancellationProbe) {
        check(cancellationProbe);
        for (int index = 0; index < rows.size(); index++) {
            if ((index + 1) % 256 == 0) {
                check(cancellationProbe);
            }
        }
    }
    private static Comparator<ReportRow> comparator(List<ReportDatasetOrder> orders,
                                                    ReportCancellationProbe cancellationProbe) {
        int[] comparisons = new int[1];
        return (left, right) -> {
            if (++comparisons[0] % 256 == 0) {
                check(cancellationProbe);
            }
            for (ReportDatasetOrder order : orders) {
                ReportScalar a = field(left, order.fieldKey()), b = field(right, order.fieldKey());
                int compared = compare(a, b);
                if (compared != 0) {
                    if (a instanceof ReportScalar.NullValue || b instanceof ReportScalar.NullValue) return compared;
                    return order.direction() == ReportSortDirection.ASC ? compared : -compared;
                }
            }
            return 0;
        };
    }
    private static ReportScalar field(ReportRow row, String field) { ReportScalar value = row.values().get(field); if (value == null) throw new ReportExecutionFailure("REPORT_DATASET_ORDER_FIELD_MISSING", "missing order field: " + field); return value; }
    private static int compare(ReportScalar a, ReportScalar b) {
        if (a instanceof ReportScalar.NullValue) return b instanceof ReportScalar.NullValue ? 0 : 1;
        if (b instanceof ReportScalar.NullValue) return -1;
        if (a.type() != b.type()) throw new ReportExecutionFailure("REPORT_DATASET_ORDER_TYPE", "sort values must have matching types");
        return switch (a) { case ReportScalar.NumberValue value -> value.value().compareTo(((ReportScalar.NumberValue) b).value()); case ReportScalar.TextValue value -> compareText(value.value(), ((ReportScalar.TextValue) b).value()); case ReportScalar.BooleanValue value -> value.value().compareTo(((ReportScalar.BooleanValue) b).value()); case ReportScalar.DateValue value -> value.value().compareTo(((ReportScalar.DateValue) b).value()); case ReportScalar.DateTimeValue value -> value.value().compareTo(((ReportScalar.DateTimeValue) b).value()); case ReportScalar.ErrorValue ignored -> throw new ReportExecutionFailure("REPORT_DATASET_ORDER_ERROR", "error values cannot be ordered"); case ReportScalar.NullValue ignored -> 0; };
    }
    private static int compareText(String left, String right) {
        int leftIndex = 0;
        int rightIndex = 0;
        while (leftIndex < left.length() && rightIndex < right.length()) {
            int leftCodePoint = left.codePointAt(leftIndex);
            int rightCodePoint = right.codePointAt(rightIndex);
            if (leftCodePoint != rightCodePoint) {
                return Integer.compare(leftCodePoint, rightCodePoint);
            }
            leftIndex += Character.charCount(leftCodePoint);
            rightIndex += Character.charCount(rightCodePoint);
        }
        if (leftIndex == left.length() && rightIndex == right.length()) {
            return 0;
        }
        return leftIndex == left.length() ? -1 : 1;
    }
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
