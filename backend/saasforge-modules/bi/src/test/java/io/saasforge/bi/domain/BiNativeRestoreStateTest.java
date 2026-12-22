package io.saasforge.bi.domain;

import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiValidationResult;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Domain state contracts; native publication and parent restoration are verified separately in PostgreSQL. */
class BiNativeRestoreStateTest {
    private static final Instant NOW = Instant.parse("2026-10-03T10:00:00Z");

    @Test
    void dimensionRestorationRequiresAnArchivedVersion() {
        var draft = BiDimensionVersion.draft(11L, 1L, 12L, 1, 13L, 14L, "category", DimensionValueType.STRING,
                DimensionSemanticType.CATEGORY, List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, null, null, 7L, NOW);
        var published = draft.withValidation(validation(draft.contentDigest()), 7L, NOW).publish(7L, NOW);
        assertThatThrownBy(() -> published.restorePublished(7L, NOW)).isInstanceOf(IllegalStateException.class)
                .hasMessage("only ARCHIVED Dimension can be restored");
    }

    @Test
    void chartRestorationRequiresAnArchivedVersion() {
        var draft = BiChartVersion.draft(11L, 1L, 12L, 1, 14L, BiChartType.TABLE, List.of(), List.of(), null, null,
                new BiChartStyle(true, true, false, List.of(), null), 7L, NOW);
        var published = draft.withValidation(validation(draft.contentDigest()), 7L, NOW).publish(7L, NOW);
        assertThatThrownBy(() -> published.restorePublished(7L, NOW)).isInstanceOf(IllegalStateException.class)
                .hasMessage("only ARCHIVED Chart can be restored");
    }

    @Test
    void dashboardRestorationRequiresAnArchivedVersion() {
        var draft = BiDashboardVersion.draft(11L, 1L, 12L, 1, "概览", null, null, null, DashboardLayout.standard(),
                List.of(), List.of(), List.of(), 7L, NOW);
        var published = draft.withValidation(validation(draft.contentDigest()), 7L, NOW).publish(7L, NOW);
        assertThatThrownBy(() -> published.restorePublished(7L, NOW)).isInstanceOf(IllegalStateException.class)
                .hasMessage("only ARCHIVED Dashboard can be restored");
    }

    private static BiValidationResult validation(String digest) {
        return new BiValidationResult(true, digest, List.of(), NOW);
    }
}
