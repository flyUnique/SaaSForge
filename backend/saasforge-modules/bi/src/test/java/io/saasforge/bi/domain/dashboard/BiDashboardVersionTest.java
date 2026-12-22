package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiDashboardVersionTest {

    private static final Instant CREATED = Instant.parse("2026-08-11T08:00:00Z");

    @Test
    void stableStartsDisabledNonDefaultAndEnforcesExactTextBounds() {
        BiDashboard dashboard = BiDashboard.create(
                1L, 2L, "A".repeat(64), "N".repeat(120),
                "D".repeat(500), 3L, CREATED);

        assertThat(dashboard.enabled()).isFalse();
        assertThat(dashboard.isDefault()).isFalse();
        assertThat(dashboard.displayOrder()).isZero();
        assertThat(dashboard.currentPublishedVersionId()).isNull();
        assertThatThrownBy(() -> BiDashboard.create(
                1L, 2L, "A".repeat(65), "Dashboard", null, 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiDashboard.create(
                1L, 2L, "OK", "N".repeat(121), null, 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> BiDashboard.create(
                1L, 2L, "OK", "Dashboard", "D".repeat(501), 3L, CREATED))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void orderedChildrenParticipateInDashboardDigestButLifecycleFactsDoNot() {
        BiDashboardVersion first = draft(List.of(widget("a", 101L, 0, 0, true),
                widget("b", 102L, 6, 0, true)), filters(), bindings());
        BiDashboardVersion second = draft(List.of(widget("b", 102L, 6, 0, true),
                widget("a", 101L, 0, 0, true)), filters(), bindings());

        BiValidationResult validation = new BiValidationResult(
                true, first.contentDigest(), List.of(), CREATED.plusSeconds(1));
        BiDashboardVersion published = first.withValidation(validation, 7L, CREATED.plusSeconds(1)).publish(9L, CREATED.plusSeconds(2));

        assertThat(first.contentDigest()).isNotEqualTo(second.contentDigest());
        assertThat(published.contentDigest()).isEqualTo(first.contentDigest());
        assertThat(published.recalculateContentDigest()).isEqualTo(first.contentDigest());
        assertThat(first.withValidation(validation, 7L, CREATED.plusSeconds(1)).status())
                .isEqualTo(BiVersionStatus.DRAFT);
        assertThat(published.status()).isEqualTo(BiVersionStatus.PUBLISHED);
        assertThat(published.archive(7L, CREATED.plusSeconds(3)).status())
                .isEqualTo(BiVersionStatus.ARCHIVED);
    }

    @Test
    void customRendererIsCanonicalizedValidatedAndParticipatesInDigest() {
        BiDashboardVersion grid = draft(List.of(widget("a", 101L, 0, 0, true)),
                filters(), bindings());
        BiDashboardVersion custom = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, null,
                BiDashboardRendererSpec.custom(
                        "SUMMARY_PANEL",
                        "{\"sections\":[\"summary\"],\"theme\":\"emerald\"}"),
                DashboardLayout.standard(), grid.widgets(), grid.filters(),
                grid.filterBindings(), 9L, CREATED);

        assertThat(grid.rendererSpec()).isEqualTo(BiDashboardRendererSpec.grid());
        assertThat(custom.rendererSpec().rendererType())
                .isEqualTo(BiDashboardRendererType.CUSTOM);
        assertThat(custom.rendererSpec().rendererConfigPayload())
                .isEqualTo("{\"sections\":[\"summary\"],\"theme\":\"emerald\"}");
        assertThat(custom.contentDigest()).isNotEqualTo(grid.contentDigest());
        assertThat(custom.recalculateContentDigest()).isEqualTo(custom.contentDigest());
        BiDashboardVersion published = custom.withValidation(new BiValidationResult(
                        true, custom.contentDigest(), List.of(), CREATED.plusSeconds(1)), 7L, CREATED.plusSeconds(1)).publish(10L, CREATED.plusSeconds(2));
        assertThat(published.cloneDraft(12L, 2, 10L, CREATED.plusSeconds(3)).rendererSpec())
                .isEqualTo(custom.rendererSpec());

        assertThatThrownBy(() -> BiDashboardRendererSpec.custom(
                "daily-operation-report", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rendererKey");
        assertThatThrownBy(() -> BiDashboardRendererSpec.custom(
                "SUMMARY_PANEL", "[]"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rendererConfigPayload");
        assertThatThrownBy(() -> new BiDashboardRendererSpec(
                BiDashboardRendererType.GRID, "SUMMARY_PANEL", "{}"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRID");
    }

    @Test
    void enforcesDashboardCapacityKeysTargetsAndLayoutIncludingHiddenWidgets() {
        assertThatThrownBy(() -> draft(manyWidgets(51), filters(), bindings()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("widgets");
        assertThatThrownBy(() -> draft(List.of(widget("same", 101L, 0, 0, true),
                        widget("same", 102L, 6, 0, true)), filters(), bindings()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("widgetKey");
        assertThatThrownBy(() -> draft(List.of(widget("a", 101L, 0, 0, true),
                        widget("b", 102L, 5, 0, false)), filters(), bindings()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("overlap");
        assertThatThrownBy(() -> new BiDashboardWidget(
                "bad", 101L, Integer.MAX_VALUE, 0, 1, 1, 1, 1,
                null, true, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> draft(List.of(widget("a", 101L, 0, 0, true)),
                        manyFilters(21), bindings()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("filters");
        assertThatThrownBy(() -> draft(List.of(widget("a", 101L, 0, 0, true)),
                        filters(), List.of(binding("region", "a", 101L, 201L, null),
                                binding("region", "a", 101L, 201L, null))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("binding");
    }

    @Test
    void validatesScalarDefaultsAndRejectsUnsupportedMultiValueDefaults() {
        assertThat(new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING, DimensionFilterOperator.EQ,
                false, new BiScalar(BiScalarType.STRING, "HK"))).isNotNull();
        assertThatThrownBy(() -> new BiDashboardFilter(
                "region", "Region", DimensionValueType.INTEGER, DimensionFilterOperator.EQ,
                false, new BiScalar(BiScalarType.STRING, "HK")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING, DimensionFilterOperator.IN,
                false, new BiScalar(BiScalarType.STRING, "HK")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new BiDashboardFilter(
                "required", "Required", DimensionValueType.STRING, DimensionFilterOperator.EQ,
                true, null)).isNotNull();
    }

    private static BiDashboardVersion draft(
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> bindings
    ) {
        return BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, null,
                DashboardLayout.standard(), widgets, filters, bindings, 9L, CREATED);
    }

    private static List<BiDashboardWidget> manyWidgets(int count) {
        List<BiDashboardWidget> widgets = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            widgets.add(widget("w" + index, 1000L + index, 0, index, true));
        }
        return widgets;
    }

    private static List<BiDashboardFilter> manyFilters(int count) {
        List<BiDashboardFilter> filters = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            filters.add(new BiDashboardFilter(
                    "f" + index, "Filter " + index, DimensionValueType.STRING,
                    DimensionFilterOperator.EQ, false, null));
        }
        return filters;
    }

    private static List<BiDashboardFilter> filters() {
        return List.of(new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING,
                DimensionFilterOperator.EQ, false, null));
    }

    private static List<BiDashboardFilterBinding> bindings() {
        return List.of(binding("region", "a", 101L, 201L, null));
    }

    private static BiDashboardFilterBinding binding(
            String filterKey,
            String widgetKey,
            Long chartVersionId,
            Long dimensionVersionId,
            String parameterName
    ) {
        return new BiDashboardFilterBinding(
                filterKey, widgetKey, chartVersionId, dimensionVersionId, parameterName);
    }

    private static BiDashboardWidget widget(
            String key,
            Long chartVersionId,
            int x,
            int y,
            boolean visible
    ) {
        return new BiDashboardWidget(
                key, chartVersionId, x, y, 6, 2, 2, 1,
                null, visible, null);
    }
}
