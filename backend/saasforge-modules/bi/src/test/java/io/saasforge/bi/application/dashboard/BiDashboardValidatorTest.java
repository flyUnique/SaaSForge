package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiDependencySelection;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartDimensionDependency;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiDashboardValidatorTest {

    private static final Instant NOW = Instant.parse("2026-08-11T08:00:00Z");

    private final BiPermissionCatalogPort permissionCatalog = mock(BiPermissionCatalogPort.class);
    private final BiDashboardValidator validator = new BiDashboardValidator(
            permissionCatalog, new RegisteredBiDashboardRenderers(List.of(
                    new io.saasforge.bi.application.port.BiDashboardRendererDefinition(
                            "SUMMARY_PANEL", "v1", java.util.Map.of("primary", true), java.util.Map.of("dense", false)))),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsExplicitCustomRendererSlotsWithoutBusinessSpecificKeys() {
        BiDashboardVersion dashboard = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Summary", null, null, null,
                BiDashboardRendererSpec.custom("SUMMARY_PANEL",
                        "{\"slots\":{\"primary\":\"w0\"},\"options\":{\"dense\":true}}"),
                DashboardLayout.standard(), List.of(widget("w0", 101L, 0)),
                List.of(), List.of(), 9L, NOW);

        assertThat(validator.validate(stable(), dashboard, validChartDependencies(), BiDependencySelection.CURRENT).valid()).isTrue();
    }

    @Test
    void blocksWellFormedCustomRendererThatHasNoDeployedProgram() {
        var dashboard = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Undeployed", null, null, null,
                BiDashboardRendererSpec.custom("UNDEPLOYED", "{\"slots\":{\"primary\":\"w0\"}}"),
                DashboardLayout.standard(), List.of(widget("w0", 101L, 0)),
                List.of(), List.of(), 9L, NOW);

        assertThat(validator.validate(stable(), dashboard, validChartDependencies(), BiDependencySelection.CURRENT).issues())
                .extracting("code").contains("BI_DASHBOARD_RENDERER_UNAVAILABLE");
    }

    @Test
    void rendererContractRejectsUnknownSlotsMissingRequiredSlotsAndUnknownOptions() {
        for (String config : List.of("{\"slots\":{}}", "{\"slots\":{\"primary\":\"w0\",\"unknown\":\"w0\"}}",
                "{\"slots\":{\"primary\":\"w0\"},\"options\":{\"unknown\":true}}")) {
            var dashboard = BiDashboardVersion.draft(11L, 2L, 3L, 1, "Contract", null, null, null,
                    BiDashboardRendererSpec.custom("SUMMARY_PANEL", config), DashboardLayout.standard(),
                    List.of(widget("w0", 101L, 0)), List.of(), List.of(), 9L, NOW);
            assertThat(validator.validate(stable(), dashboard, validChartDependencies(), BiDependencySelection.CURRENT).issues())
                    .extracting("code").contains("BI_DASHBOARD_RENDERER_CONTRACT_MISMATCH");
        }
    }

    @Test
    void accumulatesCapacityPermissionDigestAndBindingIssuesWithoutLeakingDetails() {
        when(permissionCatalog.isEnabled(2L, "bi:custom:view")).thenReturn(false);
        BiDashboardVersion draft = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, "bi:custom:view",
                DashboardLayout.standard(), manyWidgets(50), filters(),
                List.of(new BiDashboardFilterBinding(
                        "region", "w0", 1000L, 7000L, null)), 9L, NOW);
        BiDashboardVersion dashboard = staleDigest(draft);
        BiDashboardDependencies dependencies = BiDashboardDependencies.withDatasetCount(21);

        BiValidationResult result = validator.validate(
                stable(), dashboard, dependencies, BiDependencySelection.CURRENT);

        assertThat(result.valid()).isFalse();
        assertThat(result.issues()).extracting("code").contains(
                "BI_DASHBOARD_DATASET_LIMIT",
                "BI_DASHBOARD_BINDING_INVALID",
                "BI_DASHBOARD_PERMISSION_INVALID",
                "BI_DASHBOARD_DIGEST_INVALID");
        assertThat(result.issues()).allSatisfy(issue ->
                assertThat(issue.message()).doesNotContain("7000", "9000"));
    }

    @Test
    void newPublicationRejectsArchivedDriftButPinnedReplayAcceptsExecutableArchivedHistory() {
        BiDashboardVersion dashboard = draft();
        BiDashboardDependencies archivedDependencies =
                archivedChartDependencies();

        assertThat(validator.validate(stable(), dashboard, archivedDependencies, BiDependencySelection.CURRENT)
                .issues())
                .extracting("code")
                .contains("BI_DASHBOARD_DEPENDENCY_CHANGED");
        assertThat(validator.validate(stable(), dashboard, archivedDependencies, BiDependencySelection.PINNED)
                .valid()).isTrue();
    }

    @Test
    void uniqueDatasetLimitIsDerivedFromPinnedChartDependencies() {
        BiDashboardVersion dashboard = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, null,
                DashboardLayout.standard(), manyWidgets(21), List.of(), List.of(), 9L, NOW);
        BiDashboardDependencies dependencies = BiDashboardDependencies.withDatasetCount(21);

        assertThat(validator.validate(stable(), dashboard, dependencies, BiDependencySelection.CURRENT)
                .issues())
                .extracting("code")
                .contains("BI_DASHBOARD_DATASET_LIMIT");
    }

    @Test
    void widgetsRequireExactPinnedChartDependencyEvenWithoutFilterBindings() {
        BiDashboardVersion dashboard = BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, null,
                DashboardLayout.standard(), List.of(widget("w0", 101L, 0)),
                List.of(), List.of(), 9L, NOW);

        assertThat(validator.validate(stable(), dashboard, BiDashboardDependencies.empty(), BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_DEPENDENCY_CHANGED");
    }

    @Test
    void bindingTargetsMustBelongToPinnedChartAndDatasetParameterContract() {
        BiDashboardDependencies dependencies = validChartDependencies();

        assertThat(validator.validate(stable(), draft(), dependencies, BiDependencySelection.CURRENT)
                .valid()).isTrue();
        assertThat(validator.validate(stable(), draftWithBinding(
                        new BiDashboardFilterBinding(
                                "region", "w0", 101L, 999L, null)),
                dependencies, BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_BINDING_INVALID");
        assertThat(validator.validate(stable(), draftWithBinding(
                        new BiDashboardFilterBinding(
                                "region", "w0", 101L, null, "missing")),
                dependencies, BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_BINDING_INVALID");
        assertThat(validator.validate(stable(), draftWithFilterAndBinding(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.STRING,
                                DimensionFilterOperator.IN, false, null),
                        new BiDashboardFilterBinding(
                                "region", "w0", 101L, null, "region_param")),
                dependencies, BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_BINDING_INVALID");
        assertThat(validator.validate(stable(), draftWithFilterAndBinding(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.INTEGER,
                                DimensionFilterOperator.EQ, false,
                                new BiScalar(BiScalarType.INTEGER, 1L)),
                        new BiDashboardFilterBinding(
                                "region", "w0", 101L, 201L, null)),
                dependencies, BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_BINDING_INVALID");
        assertThat(validator.validate(stable(), draftWithFilterAndBinding(
                        new BiDashboardFilter(
                                "region", "Region", DimensionValueType.STRING,
                                DimensionFilterOperator.GTE, false, null),
                        new BiDashboardFilterBinding(
                                "region", "w0", 101L, 201L, null)),
                dependencies, BiDependencySelection.CURRENT).issues())
                .extracting("code")
                .contains("BI_DASHBOARD_BINDING_INVALID");
    }

    private static BiDashboard stable() {
        return BiDashboard.create(3L, 2L, "SALES", "Sales", null, 9L, NOW);
    }

    private static BiDashboardVersion draft() {
        return draftWithBinding(new BiDashboardFilterBinding(
                "region", "w0", 101L, 201L, null));
    }

    private static BiDashboardVersion draftWithBinding(BiDashboardFilterBinding binding) {
        return draftWithFilterAndBinding(filters().getFirst(), binding);
    }

    private static BiDashboardVersion draftWithFilterAndBinding(
            BiDashboardFilter filter,
            BiDashboardFilterBinding binding
    ) {
        return BiDashboardVersion.draft(
                11L, 2L, 3L, 1, "Sales", null, null, null,
                DashboardLayout.standard(), List.of(widget("w0", 101L, 0)),
                List.of(filter), List.of(binding),
                9L, NOW);
    }

    private static BiDashboardDependencies archivedChartDependencies() {
        var current = validChartDependencies();
        var dependency = current.charts().getFirst();
        return new BiDashboardDependencies(List.of(new BiDashboardDependencies.BiDashboardChartDependency(
                dependency.chart(), dependency.chartVersion().archive(7L, NOW), dependency.chartDependencies())), 0);
    }

    private static BiDashboardDependencies validChartDependencies() {
        BiDatasetVersion datasetVersion = publishedDataset();
        BiDataset dataset = new BiDataset(
                20L, 2L, "DATA", "Data", null, datasetVersion.versionId(),
                true, 9L, 9L, NOW.minusSeconds(100), NOW.minusSeconds(100), 0L);
        BiDimensionVersion dimensionVersion = publishedDimension();
        BiDimension dimension = new BiDimension(
                31L, 2L, dataset.id(), "REGION", "Region", null,
                dimensionVersion.versionId(), true, 9L, 9L,
                NOW.minusSeconds(90), NOW.minusSeconds(90), 0L);
        BiChartVersion chartVersion = publishedChart(datasetVersion, dimensionVersion);
        BiChart chart = new BiChart(
                10L, 2L, "CHART", "Chart", null, chartVersion.versionId(),
                true, 9L, 9L, NOW.minusSeconds(80), NOW.minusSeconds(80), 0L);
        return new BiDashboardDependencies(
                List.of(new BiDashboardDependencies.BiDashboardChartDependency(
                        chart, chartVersion, new BiChartDependencies(
                        dataset, datasetVersion,
                        List.of(new BiChartDimensionDependency(dimension, dimensionVersion)),
                        List.of()))),
                0);
    }

    private static BiChartVersion publishedChart(
            BiDatasetVersion datasetVersion,
            BiDimensionVersion dimensionVersion
    ) {
        BiChartVersion draft = BiChartVersion.draft(
                101L, 2L, 10L, 1, datasetVersion.versionId(), BiChartType.TABLE,
                List.of(new BiChartDimensionBinding(
                        dimensionVersion.versionId(),
                        BiChartDimensionRole.TABLE_COLUMN, 0, null)),
                List.of(), null, 100,
                new BiChartStyle(false, true, false, List.of("#112233"), null),
                9L, NOW.minusSeconds(70));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(60)), 7L, NOW.minusSeconds(60)).publish(9L, NOW.minusSeconds(50));
    }

    private static BiDimensionVersion publishedDimension() {
        BiDimensionVersion draft = BiDimensionVersion.draft(
                201L, 2L, 31L, 1, 20L, 200L, "region",
                DimensionValueType.STRING, DimensionSemanticType.CATEGORY, List.of(),
                null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.IS_NULL),
                "(none)", null, "ASC", 9L, NOW.minusSeconds(80));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(70)), 7L, NOW.minusSeconds(70)).publish(9L, NOW.minusSeconds(60));
    }

    private static BiDatasetVersion publishedDataset() {
        BiPublishedQuery query = new BiPublishedQuery(70L, "dashboard_query", 71L, 1, "a".repeat(64), 72L, 73L, "b".repeat(64), "{\"properties\":{\"region_param\":{\"type\":\"string\"}},"
                        + "\"required\":[],\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"}]", 1000, 30, "orders", BiDataScopeEnforcement.SQL_GUARD, "c".repeat(64));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 2L, 20L, 1, query,
                List.of(DatasetParameterBinding.viewerFilter(
                        "region_param", "region", false, null)),
                1000, 10, 180, 9L, NOW.minusSeconds(100));
        return draft.withValidation(new BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW.minusSeconds(90)), 7L, NOW.minusSeconds(90)).publish(9L, NOW.minusSeconds(80));
    }

    private static List<BiDashboardWidget> manyWidgets(int count) {
        List<BiDashboardWidget> widgets = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            widgets.add(widget("w" + index, 1000L + index, index));
        }
        return widgets;
    }

    private static BiDashboardWidget widget(String key, Long chartVersionId, int y) {
        return new BiDashboardWidget(key, chartVersionId, 0, y, 12, 1, 1, 1,
                null, true, null);
    }

    private static List<BiDashboardFilter> filters() {
        return List.of(new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING,
                DimensionFilterOperator.EQ, false, null));
    }

    private static BiDashboardVersion staleDigest(BiDashboardVersion draft) {
        return new BiDashboardVersion(
                draft.versionId(), draft.appId(), draft.dashboardId(),
                draft.revisionNo(), draft.status(), draft.title(), draft.subtitle(),
                draft.description(), draft.viewPermissionCode(), draft.gridColumns(),
                draft.rowHeight(), draft.gridGap(), draft.widgets(), draft.filters(),
                draft.filterBindings(), "f".repeat(64), draft.validation(), draft.audit(),
                draft.versionNo());
    }
}
