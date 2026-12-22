package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.execution.ReportLookupIndex;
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

class ReportLookupIndexBuilderTest {

    @Test
    void retainsOnlyTheDeclaredValueColumnAndUsesExactKeys() {
        ReportLookupIndex index = new ReportLookupIndexBuilder().build(table(), "id", "name");

        assertThat(index.resolve(ReportScalar.text("a"))).isEqualTo(ReportScalar.text("Alpha"));
        assertThat(index.resolve(ReportScalar.text("missing"))).isEqualTo(ReportScalar.nullValue());
    }

    @Test
    void rejectsDuplicateAndNullKeys() {
        ReportTable duplicate = new ReportTable(columns(), List.of(row("a", "Alpha"), row("a", "Again")));
        ReportTable nullKey = new ReportTable(columns(), List.of(new ReportRow(Map.of(
                "id", ReportScalar.nullValue(), "name", ReportScalar.text("Alpha")))));

        assertThatThrownBy(() -> new ReportLookupIndexBuilder().build(duplicate, "id", "name"))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_LOOKUP_DUPLICATE_KEY");
        assertThatThrownBy(() -> new ReportLookupIndexBuilder().build(nullKey, "id", "name"))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_LOOKUP_NULL_KEY");
    }

    @Test
    void checksCancellationBeforeBuildingAndAfterEvery256Rows() {
        AtomicInteger checks = new AtomicInteger();
        ReportCancellationProbe probe = () -> {
            if (checks.incrementAndGet() == 2) {
                throw new IllegalStateException("cancelled");
            }
        };

        assertThatThrownBy(() -> new ReportLookupIndexBuilder().build(table(256), "id", "name", probe))
                .isInstanceOf(ReportExecutionFailure.class)
                .extracting("code").isEqualTo("REPORT_EXECUTION_CANCELLED");
        assertThat(checks).hasValue(2);
    }

    private static ReportTable table() { return new ReportTable(columns(), List.of(row("a", "Alpha"), row("b", "Beta"))); }
    private static ReportTable table(int rows) {
        java.util.ArrayList<ReportRow> values = new java.util.ArrayList<>();
        for (int index = 0; index < rows; index++) {
            values.add(row("id" + index, "Name " + index));
        }
        return new ReportTable(columns(), values);
    }
    private static List<ReportColumn> columns() { return List.of(new ReportColumn("id", ReportValueType.TEXT), new ReportColumn("name", ReportValueType.TEXT)); }
    private static ReportRow row(String id, String name) { return new ReportRow(Map.of("id", ReportScalar.text(id), "name", ReportScalar.text(name))); }
}
