package io.saasforge.reporting.domain.formula;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportEvaluationContextTest {

    @Test
    void rowBindingsShadowGlobalsWithoutChangingEarlierContextsOrAcceptingExternalMutations() {
        Map<String, ReportScalar> input = new LinkedHashMap<>(Map.of("a", ReportScalar.number("1")));
        ReportEvaluationContext base = new ReportEvaluationContext(Map.of(), input, new ReportRow(Map.of()),
                Map.of("cell:a", ReportScalar.number("1")), ReportLookupResolver.none(),
                Instant.EPOCH, ZoneOffset.UTC, Locale.ROOT);
        input.put("a", ReportScalar.number("99"));
        ReportEvaluationContext first = base.withCalculatedCell("a", ReportScalar.number("2"));
        ReportEvaluationContext second = first.withCalculatedCell("b", ReportScalar.number("3"));
        ReportEvaluationContext nextRow = base.withCurrentRow(new ReportRow(Map.of("id", ReportScalar.text("next"))));

        assertThat(base.cells()).containsExactly(Map.entry("a", ReportScalar.number("1")));
        assertThat(first.cells()).containsExactly(Map.entry("a", ReportScalar.number("2")));
        assertThat(second.cells()).containsOnly(Map.entry("a", ReportScalar.number("2")),
                Map.entry("b", ReportScalar.number("3")));
        assertThat(second.nodeValues()).containsEntry("cell:a", ReportScalar.number("2"))
                .containsEntry("cell:b", ReportScalar.number("3"));
        assertThat(nextRow.cells()).doesNotContainKey("b");
        assertThatThrownBy(() -> second.cells().put("c", ReportScalar.number("4")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> second.cells().entrySet().iterator().next().setValue(ReportScalar.nullValue()))
                .isInstanceOf(UnsupportedOperationException.class);
    }
}
