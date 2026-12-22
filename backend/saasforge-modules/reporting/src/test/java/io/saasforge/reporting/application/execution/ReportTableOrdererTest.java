package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportDatasetOrder;
import io.saasforge.reporting.domain.definition.ReportSortDirection;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;
import io.saasforge.reporting.domain.formula.ReportValueType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportTableOrdererTest {

    @Test
    void appliesDescendingOrderWithNullsLastAndUnicodeCodePointTextOrder() {
        ReportTable ordered = new ReportTableOrderer().order(table(), List.of(new ReportDatasetOrder("name", ReportSortDirection.DESC)), false);

        assertThat(ordered.rows()).extracting(row -> row.values().get("name"))
                .containsExactly(ReportScalar.text("z"), ReportScalar.text("a"), ReportScalar.nullValue());
    }

    @Test
    void ordersTextByUnicodeCodePointInsteadOfUtf16CodeUnit() {
        ReportTable ordered = new ReportTableOrderer().order(
                new ReportTable(columns(), List.of(row("\uD83D\uDE00"), row("\uE000"))),
                List.of(new ReportDatasetOrder("name", ReportSortDirection.ASC)), false);

        assertThat(ordered.rows()).extracting(row -> row.values().get("name"))
                .containsExactly(ReportScalar.text("\uE000"), ReportScalar.text("\uD83D\uDE00"));
    }

    @Test
    void rejectsDuplicateCompleteKeysWhenAUniqueTerminalKeyIsRequired() {
        ReportTable duplicate = new ReportTable(columns(), List.of(row("a"), row("a")));

        assertThatThrownBy(() -> new ReportTableOrderer().order(duplicate,
                List.of(new ReportDatasetOrder("name", ReportSortDirection.ASC)), true))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_DATASET_NON_UNIQUE_ORDER");
    }

    @Test
    void checksCancellationBeforeOrderingAndAfterEvery256Rows() {
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 2) {
                throw new IllegalStateException("cancelled");
            }
        };

        assertThatThrownBy(() -> new ReportTableOrderer().order(table(256),
                List.of(new ReportDatasetOrder("name", ReportSortDirection.ASC)), false, probe))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
        assertThat(checks).hasValue(2);
    }

    @Test
    void checksCancellationDuringSortComparisons() {
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 3) {
                throw new IllegalStateException("cancelled");
            }
        };

        assertThatThrownBy(() -> new ReportTableOrderer().order(shuffledTable(300),
                List.of(new ReportDatasetOrder("name", ReportSortDirection.ASC)), false, probe))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
        assertThat(checks).hasValue(3);
    }

    private static ReportTable table() { return new ReportTable(columns(), List.of(row("a"), row(null), row("z"))); }
    private static ReportTable table(int rows) {
        java.util.ArrayList<ReportRow> values = new java.util.ArrayList<>();
        for (int index = 0; index < rows; index++) {
            values.add(row("name_" + index));
        }
        return new ReportTable(columns(), values);
    }
    private static ReportTable shuffledTable(int rows) {
        java.util.ArrayList<ReportRow> values = new java.util.ArrayList<>();
        for (int index = 0; index < rows; index++) {
            values.add(row("name_" + ((index * 37) % rows)));
        }
        return new ReportTable(columns(), values);
    }
    private static List<ReportColumn> columns() { return List.of(new ReportColumn("name", ReportValueType.TEXT)); }
    private static ReportRow row(String name) { return new ReportRow(Map.of("name", name == null ? ReportScalar.nullValue() : ReportScalar.text(name))); }
}
