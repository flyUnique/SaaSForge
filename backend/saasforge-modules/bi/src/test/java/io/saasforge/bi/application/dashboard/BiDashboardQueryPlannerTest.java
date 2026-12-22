package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.APP_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiDashboardQueryPlannerTest {

    private final BiChartRepository chartRepository = mock(BiChartRepository.class);
    private final BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
    private final BiDashboardQueryPlanner planner = new BiDashboardQueryPlanner(
            chartRepository, datasetRepository, semanticRepository);

    @Test
    void deduplicatesDatasetPlansByDatasetVersionAndNormalizedViewerParameters() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(
                        BiDashboardRuntimeFixtures.widget("sales-a", 500L, 0),
                        BiDashboardRuntimeFixtures.widget("sales-b", 500L, 5)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(
                        BiDashboardRuntimeFixtures.parameterBinding("sales-a", 500L),
                        BiDashboardRuntimeFixtures.parameterBinding("sales-b", 500L)));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);

        BiDashboardQueryPlan plan = planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("sales-a", "sales-b"), false));

        assertThat(plan.datasetPlans()).singleElement().satisfies(dataset -> {
            assertThat(dataset.datasetVersion().versionId()).isEqualTo(200L);
            assertThat(dataset.parameters()).containsEntry(
                    "region", new BiScalar(BiScalarType.STRING, "HK"));
            assertThat(dataset.widgetKeys()).containsExactly("sales-a", "sales-b");
        });
        assertThat(plan.waitingWidgets()).isEmpty();
        assertThat(plan.errorWidgets()).isEmpty();
        assertThat(plan.widgetsByKey().keySet()).containsExactly("sales-a", "sales-b");
    }

    @Test
    void failingBatchDimensionSourcePreservesSuccessfulExactWidgetFallback() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(semanticRepository.findPinnedDimensions(
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenThrow(new IllegalStateException("batch transport failed"));

        BiDashboardQueryPlan plan = planner.plan(APP_ID, dashboard,
                new BiDashboardQueryCommand("TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("sales"), false));

        assertThat(plan.datasetPlans()).hasSize(1);
        assertThat(plan.errorWidgets()).isEmpty();
    }

    @Test
    void missingRequiredViewerInputCreatesWaitingWidgetAndNoDatasetPlan() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);

        BiDashboardQueryPlan plan = planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false));

        assertThat(plan.datasetPlans()).isEmpty();
        assertThat(plan.waitingWidgets()).containsOnlyKeys("sales");
        assertThat(plan.waitingWidgets().get("sales"))
                .isEqualTo("BI_REQUIRED_INPUT_MISSING");
        assertThat(plan.errorWidgets()).isEmpty();
    }

    @Test
    void unavailableDependencyCreatesWidgetErrorWithoutBlockingIndependentDataset() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(
                        BiDashboardRuntimeFixtures.widget("broken", 500L, 0),
                        BiDashboardRuntimeFixtures.widget("good", 501L, 5)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(
                        BiDashboardRuntimeFixtures.parameterBinding("broken", 500L),
                        BiDashboardRuntimeFixtures.parameterBinding("good", 501L)));
        when(chartRepository.findPinnedAggregate(APP_ID, 500L))
                .thenReturn(java.util.Optional.empty());
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                51L, 501L, 21L, 201L);

        BiDashboardQueryPlan plan = planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("broken", "good"), false));

        assertThat(plan.errorWidgets()).containsEntry(
                "broken", "BI_DEPENDENCY_UNAVAILABLE");
        assertThat(plan.datasetPlans()).singleElement().satisfies(dataset ->
                assertThat(dataset.widgetKeys()).containsExactly("good"));
    }

    @Test
    void archivedPinnedDependenciesCanBeReplayedWhenStableResourceStaysEnabled() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("historical", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("historical", 500L)));
        BiDashboardRuntimeFixtures.stubArchivedClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);

        BiDashboardQueryPlan plan = planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("historical"), false));

        assertThat(plan.datasetPlans()).singleElement().satisfies(dataset -> {
            assertThat(dataset.datasetVersion().versionId()).isEqualTo(200L);
            assertThat(dataset.widgetKeys()).containsExactly("historical");
        });
        assertThat(plan.errorWidgets()).isEmpty();
    }

    @Test
    void distinctParametersWithDelimitersDoNotMergeIntoOneDatasetPlan() {
        var dataset = BiDashboardRuntimeFixtures.datasetVersionWithBindings(
                20L, 200L, List.of(
                        DatasetParameterBinding.viewerFilter("a", "a", true, null),
                        DatasetParameterBinding.viewerFilter("b", "b", true, null)));

        String singleParameter = BiDashboardQueryPlanner.normalizedPlanKey(
                dataset,
                Map.of("a", new BiScalar(BiScalarType.STRING, "x|b=STRING:y")));
        String twoParameters = BiDashboardQueryPlanner.normalizedPlanKey(
                dataset,
                Map.of(
                        "a", new BiScalar(BiScalarType.STRING, "x"),
                        "b", new BiScalar(BiScalarType.STRING, "y")));

        assertThat(singleParameter).isNotEqualTo(twoParameters);
    }

    @Test
    void invalidFilterValueTypeAndCardinalityAreRejectedBeforeDatasetPlanning() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);

        assertThatThrownBy(() -> planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.INTEGER, 1L))),
                        Set.of("sales"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_FILTER_INVALID");
        assertThatThrownBy(() -> planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", new BiFilterValue(List.of(
                                new BiScalar(BiScalarType.STRING, "HK"),
                                new BiScalar(BiScalarType.STRING, "SG")))),
                        Set.of("sales"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_FILTER_INVALID");
    }

    @Test
    void rejectsUnknownKeysAndRequestCapsBeforeResolvingDependencies() {
        BiDashboardVersion dashboard = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(false,
                        new BiScalar(BiScalarType.STRING, "HK"))),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));

        assertThatThrownBy(() -> planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3, Map.of(), Set.of("missing"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_WIDGET_KEY_INVALID");
        assertThatThrownBy(() -> planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("unknown", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("sales"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_FILTER_INVALID");
        assertThatThrownBy(() -> planner.plan(
                APP_ID, dashboard,
                new BiDashboardQueryCommand("TEST_DASHBOARD", 2, Map.of(),
                        Set.of("sales"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_DASHBOARD_REVISION_STALE");
        assertThatThrownBy(() -> new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of(), tooManyWidgetKeys(), false))
                .isExactlyInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, tooManyFilters(), Set.of("sales"), false))
                .isExactlyInstanceOf(IllegalArgumentException.class);
    }

    private static Set<String> tooManyWidgetKeys() {
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        for (int index = 0; index < 51; index++) {
            keys.add("w" + index);
        }
        return keys;
    }

    private static Map<String, BiFilterValue> tooManyFilters() {
        java.util.LinkedHashMap<String, BiFilterValue> filters = new java.util.LinkedHashMap<>();
        for (int index = 0; index < 21; index++) {
            filters.put("f" + index, BiFilterValue.scalar(
                    new BiScalar(BiScalarType.STRING, "v" + index)));
        }
        return filters;
    }
    @org.junit.jupiter.api.BeforeEach
    void supplyExactBatchFixture() {
        org.mockito.Mockito.lenient().when(datasetRepository.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> datasetRepository.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(chartRepository.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> chartRepository.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semanticRepository.findPinnedDimensions(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semanticRepository.findPinnedDimension(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semanticRepository.findPinnedMetrics(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semanticRepository.findPinnedMetric(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
    }
}
