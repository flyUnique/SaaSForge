package io.saasforge.reporting.domain.formula;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportValueContractTest {

    @Test
    void exactScalarCarriersRejectFloatingPointNumbers() {
        assertThat(new ReportScalar.NumberValue(new BigDecimal("19.90")).value())
                .isEqualByComparingTo("19.90");
        assertThatThrownBy(() -> ReportScalar.fromUntyped(19.90d))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("floating point values are not supported");
    }

    @Test
    void numberValuesNormalizeScaleForStableEquality() {
        assertThat(ReportScalar.number("19.90")).isEqualTo(ReportScalar.number("19.9"));
        assertThat(ReportScalar.number("0.00")).isEqualTo(ReportScalar.number("0"));
    }

    @Test
    void tablePreservesColumnAndRowOrderAndDefensivelyCopiesRows() {
        Map<String, ReportScalar> source = new LinkedHashMap<>();
        source.put("amount", ReportScalar.number("19.90"));
        source.put("name", ReportScalar.text("Alpha"));
        ReportTable table = new ReportTable(
                List.of(
                        new ReportColumn("amount", ReportValueType.NUMBER),
                        new ReportColumn("name", ReportValueType.TEXT)
                ),
                List.of(new ReportRow(source))
        );
        source.clear();

        assertThat(table.columns()).extracting(ReportColumn::columnKey)
                .containsExactly("amount", "name");
        assertThat(table.rows().getFirst().values()).containsOnlyKeys("amount", "name");
        assertThatThrownBy(() -> table.rows().add(new ReportRow(Map.of())))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void tableRejectsRowsThatDoNotMatchItsExactSchema() {
        assertThatThrownBy(() -> new ReportTable(
                List.of(new ReportColumn("amount", ReportValueType.NUMBER)),
                List.of(new ReportRow(Map.of("amount", ReportScalar.text("wrong"))))
        )).hasMessage("row value type must match column type: amount");
    }
}
