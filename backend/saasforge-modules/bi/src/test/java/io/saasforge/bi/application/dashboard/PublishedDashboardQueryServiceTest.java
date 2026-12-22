package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiRuntimeLogEntry;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererType;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.APP_ID;
import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PublishedDashboardQueryServiceTest {

    private final BiDashboardRepository dashboardRepository = mock(BiDashboardRepository.class);
    private final BiChartRepository chartRepository = mock(BiChartRepository.class);
    private final BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
    private final BiDatasetLoader datasetLoader = mock(BiDatasetLoader.class);
    private final BiPermissionCatalogPort permissionCatalog = mock(BiPermissionCatalogPort.class);
    private final BiRuntimeLog runtimeLog = mock(BiRuntimeLog.class);
    private final BiMetrics metrics = mock(BiMetrics.class);
    private final PublishedDashboardQueryService service = new PublishedDashboardQueryService(
            dashboardRepository, chartRepository, datasetRepository, semanticRepository,
            datasetLoader, permissionCatalog, runtimeLog,
            Clock.fixed(NOW.plusSeconds(5), ZoneOffset.UTC), metrics);

    @Test
    void missingRequiredViewerInputReturnsWaitingWithoutExecutingDataset() {
        BiDashboardVersion version = dashboardWithOneWidgetAndRequiredInput();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);

        BiDashboardQueryResult result = service.query(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false));

        assertThat(result.widgets()).singleElement().satisfies(widget -> {
            assertThat(widget.widgetKey()).isEqualTo("sales");
            assertThat(widget.status()).isEqualTo(BiWidgetStatus.WAITING_INPUT);
            assertThat(widget.errorCode()).isEqualTo("BI_REQUIRED_INPUT_MISSING");
            assertThat(widget.data()).isNull();
        });
        verifyNoInteractions(datasetLoader);
        verify(runtimeLog).dashboardQueryCompleted(any(BiRuntimeLogEntry.class));
    }

    @Test
    void sharedDatasetFailureDoesNotFailIndependentWidgets() {
        BiDashboardVersion version = dashboardWithSharedAndIndependentWidgets();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                51L, 501L, 21L, 201L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        when(datasetLoader.load(any(), any(), org.mockito.ArgumentMatchers.eq(false)))
                .thenAnswer(invocation -> {
            BiDatasetPlan plan = invocation.getArgument(1);
            if (plan.datasetVersion().versionId().equals(200L)) {
                throw new BiRuntimeException(
                        "BI_QUERY_TIMEOUT", "timeout contains sql select * from secrets");
            }
            return rows("HK", "7");
        });

        BiDashboardQueryResult result = service.query(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of("region", BiFilterValue.scalar(
                                new BiScalar(BiScalarType.STRING, "HK"))),
                        Set.of("shared-a", "shared-b", "independent"), false));

        assertThat(result.widget("shared-a").status()).isEqualTo(BiWidgetStatus.ERROR);
        assertThat(result.widget("shared-a").errorCode()).isEqualTo("BI_QUERY_TIMEOUT");
        assertThat(result.widget("shared-a").message()).doesNotContain("select", "secrets");
        assertThat(result.widget("shared-b").errorCode()).isEqualTo("BI_QUERY_TIMEOUT");
        assertThat(result.widget("independent").status()).isEqualTo(BiWidgetStatus.SUCCESS);
        assertThat(result.widget("independent").data().categories()).containsExactly("HK");
        verify(metrics).recordDashboardQuery(
                org.mockito.ArgumentMatchers.eq(BiMetrics.QueryOutcome.ERROR),
                org.mockito.ArgumentMatchers.any());
        verify(metrics, org.mockito.Mockito.times(2)).recordWidget(
                org.mockito.ArgumentMatchers.eq(BiMetrics.WidgetOutcome.ERROR),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(BiMetrics.ErrorClass.QUERY_TIMEOUT));
        verify(metrics).recordWidget(
                org.mockito.ArgumentMatchers.eq(BiMetrics.WidgetOutcome.SUCCESS),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(BiMetrics.ErrorClass.NONE));
    }

    @Test
    void dimensionFilterBindingsShapeEachWidgetWithoutSplittingDatasetPlan() {
        BiDashboardVersion version = dashboardWithTwoDimensionFilteredWidgets();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosureWithoutParameters(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        when(datasetLoader.load(any(), any(), org.mockito.ArgumentMatchers.eq(false)))
                .thenReturn(BiDatasetLoadResult.loaded(
                new BiDatasetQueryResult(
                        List.of("region", "amount"),
                        List.of(
                                new BiDatasetRow(BiDashboardRuntimeFixtures.row("HK", "3")),
                                new BiDatasetRow(BiDashboardRuntimeFixtures.row("SG", "7"))),
                        NOW.plusSeconds(6)),
                false,
                NOW.plusSeconds(6)));

        BiDashboardQueryResult result = service.query(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of(
                                "regionA", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "HK")),
                                "regionB", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "SG"))),
                        Set.of("sales-a", "sales-b"), false));

        assertThat(result.widget("sales-a").data().categories()).containsExactly("HK");
        assertThat(result.widget("sales-a").data().series().getFirst().values())
                .containsExactly(new java.math.BigDecimal("3"));
        assertThat(result.widget("sales-b").data().categories()).containsExactly("SG");
        assertThat(result.widget("sales-b").data().series().getFirst().values())
                .containsExactly(new java.math.BigDecimal("7"));
        verify(datasetLoader).load(any(), any(), org.mockito.ArgumentMatchers.eq(false));
        ArgumentCaptor<BiRuntimeLogEntry> log = ArgumentCaptor.forClass(
                BiRuntimeLogEntry.class);
        verify(runtimeLog).dashboardQueryCompleted(log.capture());
        assertThat(log.getValue()).satisfies(entry -> {
            assertThat(entry.traceId()).isEqualTo("trace-dashboard-runtime");
            assertThat(entry.chartVersionIds()).containsExactly(500L);
            assertThat(entry.datasetVersionIds()).containsExactly(200L);
            assertThat(entry.queryVersionIds()).containsExactly(1200L);
            assertThat(entry.widgetCount()).isEqualTo(2);
            assertThat(entry.datasetCount()).isEqualTo(1);
            assertThat(entry.resultRowCount()).isZero();
            assertThat(entry.cacheOutcome()).isEqualTo(BiMetrics.CacheOutcome.MISS);
            assertThat(entry.errorClass()).isEqualTo(BiMetrics.ErrorClass.NONE);
        });
        verify(metrics).recordDashboardQuery(
                org.mockito.ArgumentMatchers.eq(BiMetrics.QueryOutcome.SUCCESS),
                org.mockito.ArgumentMatchers.any());
        verify(metrics, never()).recordCache(
                org.mockito.ArgumentMatchers.any(BiMetrics.CacheOutcome.class));
        verify(metrics, org.mockito.Mockito.times(2)).recordWidget(
                org.mockito.ArgumentMatchers.eq(BiMetrics.WidgetOutcome.SUCCESS),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(BiMetrics.ErrorClass.NONE));
    }

    @Test
    void emptyWidgetPreservesRequestTimestampsTraceAndLogBoundary() {
        BiDashboardVersion version = dashboardWithTwoDimensionFilteredWidgets();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosureWithoutParameters(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        when(datasetLoader.load(any(), any(), org.mockito.ArgumentMatchers.eq(false)))
                .thenReturn(BiDatasetLoadResult.loaded(
                new BiDatasetQueryResult(List.of("region", "amount"), List.of(),
                        NOW.plusSeconds(6)),
                true,
                NOW.plusSeconds(6)));

        BiDashboardQueryResult result = service.query(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of(
                                "regionA", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "HK")),
                                "regionB", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "SG"))),
                        Set.of(), false));

        assertThat(result.dashboardVersionId()).isEqualTo(100L);
        assertThat(result.revisionNo()).isEqualTo(3);
        assertThat(result.requestedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(result.completedAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(result.traceId()).isEqualTo("trace-dashboard-runtime");
        assertThat(result.widgets()).extracting(BiWidgetResult::status)
                .containsExactly(BiWidgetStatus.EMPTY, BiWidgetStatus.EMPTY);
        ArgumentCaptor<BiRuntimeLogEntry> log = ArgumentCaptor.forClass(
                BiRuntimeLogEntry.class);
        verify(runtimeLog).dashboardQueryCompleted(log.capture());
        assertThat(log.getValue()).satisfies(entry -> {
            assertThat(entry.widgetCount()).isEqualTo(2);
            assertThat(entry.datasetCount()).isEqualTo(1);
            assertThat(entry.resultRowCount()).isZero();
            assertThat(entry.cacheOutcome()).isEqualTo(BiMetrics.CacheOutcome.HIT);
            assertThat(entry.errorClass()).isEqualTo(BiMetrics.ErrorClass.NONE);
        });
        verify(metrics).recordDashboardQuery(
                org.mockito.ArgumentMatchers.eq(BiMetrics.QueryOutcome.EMPTY),
                org.mockito.ArgumentMatchers.any());
        verify(metrics, never()).recordCache(
                org.mockito.ArgumentMatchers.any(BiMetrics.CacheOutcome.class));
        verify(metrics, org.mockito.Mockito.times(2)).recordWidget(
                org.mockito.ArgumentMatchers.eq(BiMetrics.WidgetOutcome.EMPTY),
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq(BiMetrics.ErrorClass.NONE));
    }

    @Test
    void requestLevelPermissionFailuresDoNotProduceWidgetErrorsOrRuntimeLog() {
        BiDashboardVersion version = dashboardWithOneWidgetAndRequiredInput();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);

        assertThatThrownBy(() -> service.query(
                BiDashboardRuntimeFixtures.viewer("bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3, Map.of(), Set.of("sales"), false)))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_PERMISSION_DENIED");

        verifyNoInteractions(datasetLoader);
        verify(runtimeLog, never()).dashboardQueryCompleted(any());
    }

    @Test
    void passesSecurityContextAndForceRefreshToDatasetLoader() {
        BiDashboardVersion version = dashboardWithTwoDimensionFilteredWidgets();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosureWithoutParameters(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        when(datasetLoader.load(any(), any(), org.mockito.ArgumentMatchers.eq(true)))
                .thenReturn(BiDatasetLoadResult.loaded(
                        new BiDatasetQueryResult(List.of("region", "amount"), List.of(),
                                NOW.plusSeconds(6)),
                        false,
                        NOW.plusSeconds(6)));

        io.saasforge.security.SecurityContext context = BiDashboardRuntimeFixtures.viewer(
                "bi:dashboard:view", "bi:dashboard:extra");
        service.query(
                context,
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3,
                        Map.of(
                                "regionA", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "HK")),
                                "regionB", BiFilterValue.scalar(
                                        new BiScalar(BiScalarType.STRING, "SG"))),
                        Set.of("sales-a", "sales-b"), true));

        verify(datasetLoader).load(
                org.mockito.ArgumentMatchers.same(context), any(),
                org.mockito.ArgumentMatchers.eq(true));
    }

    @Test
    void getPublishedRejectsMalformedDashboardCodeBeforeRepositoryLookup() {
        assertThatThrownBy(() -> service.getPublished(
                BiDashboardRuntimeFixtures.viewer("bi:dashboard:view"), "bad-code"))
                .isExactlyInstanceOf(BiRuntimeException.class)
                .extracting("code").isEqualTo("BI_DASHBOARD_CODE_INVALID");

        verifyNoInteractions(dashboardRepository);
    }

    @Test
    void listPublishedFiltersByBaseAndExtraPermissionsAndDefaultOrder() {
        when(dashboardRepository.listVisiblePublished(APP_ID, 0, 100))
                .thenReturn(List.of(
                        BiDashboardRuntimeFixtures.dashboard(100L),
                        new io.saasforge.bi.domain.dashboard.BiDashboard(
                                11L, APP_ID, "HIDDEN", "Hidden", null, 101L,
                                true, false, 2, 701L, 701L, NOW, NOW, 0L)));
        when(dashboardRepository.findPinnedAggregate(APP_ID, 100L))
                .thenReturn(java.util.Optional.of(dashboardWithOneWidgetAndRequiredInput()));
        when(dashboardRepository.findPinnedAggregate(APP_ID, 101L))
                .thenReturn(java.util.Optional.of(withExtraPermission("bi:hidden")));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        when(permissionCatalog.isEnabled(APP_ID, "bi:hidden")).thenReturn(true);

        List<BiDashboardDefinitionView> definitions = service.listPublished(
                BiDashboardRuntimeFixtures.viewer("bi:dashboard:view", "bi:dashboard:extra"));

        assertThat(definitions).extracting(BiDashboardDefinitionView::dashboardCode)
                .containsExactly("TEST_DASHBOARD");
        assertThat(definitions.getFirst().gridColumns()).isEqualTo(12);
        assertThat(definitions.getFirst().rowHeight()).isPositive();
        assertThat(definitions.getFirst().gridGap()).isNotNegative();
        assertThat(definitions.getFirst().filterBindings()).hasSize(1);
        assertThat(definitions.getFirst().chartsByWidgetKey()).containsOnlyKeys("sales");
        assertThat(definitions.getFirst().chartsByWidgetKey().get("sales").chartCode())
                .isEqualTo("CHART_50");
    }

    @Test
    void publishedDefinitionExposesRendererMetadata() {
        BiDashboardVersion version = dashboardWithDailyOperationRenderer();
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);

        BiDashboardDefinitionView definition = service.getPublished(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                "TEST_DASHBOARD");

        assertThat(definition.rendererSpec().rendererType())
                .isEqualTo(BiDashboardRendererType.CUSTOM);
        assertThat(definition.rendererSpec().rendererKey())
                .isEqualTo("SUMMARY_PANEL");
        assertThat(definition.rendererSpec().rendererConfigPayload())
                .isEqualTo("{\"slots\":{\"overview\":\"sales\"}}");
    }

    @Test
    void listPublishedContinuesAfterUnauthorizedCandidatesToReturnVisibleDefinitions() {
        List<io.saasforge.bi.domain.dashboard.BiDashboard> firstPage =
                java.util.stream.LongStream.range(0, 100)
                        .mapToObj(index -> new io.saasforge.bi.domain.dashboard.BiDashboard(
                                1000L + index, APP_ID, "HIDDEN_" + index,
                                "Hidden " + index, null, 5000L + index,
                                true, false, 100 + (int) index, 701L, 701L, NOW, NOW, 0L))
                        .toList();
        when(dashboardRepository.listVisiblePublished(APP_ID, 0, 100))
                .thenReturn(firstPage);
        when(dashboardRepository.listVisiblePublished(APP_ID, 100, 100))
                .thenReturn(List.of(BiDashboardRuntimeFixtures.dashboard(100L)));
        firstPage.forEach(dashboard -> when(dashboardRepository.findPinnedAggregate(
                APP_ID, dashboard.currentPublishedVersionId()))
                .thenReturn(java.util.Optional.of(withExtraPermission("bi:hidden"))));
        when(dashboardRepository.findPinnedAggregate(APP_ID, 100L))
                .thenReturn(java.util.Optional.of(dashboardWithOneWidgetAndRequiredInput()));
        BiDashboardRuntimeFixtures.stubClosure(
                chartRepository, datasetRepository, semanticRepository,
                50L, 500L, 20L, 200L);
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);

        List<BiDashboardDefinitionView> definitions = service.listPublished(
                BiDashboardRuntimeFixtures.viewer("bi:dashboard:view", "bi:dashboard:extra"));

        assertThat(definitions).extracting(BiDashboardDefinitionView::dashboardCode)
                .containsExactly("TEST_DASHBOARD");
    }

    private static BiDashboardVersion dashboardWithOneWidgetAndRequiredInput() {
        return BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));
    }

    private static BiDashboardVersion dashboardWithDailyOperationRenderer() {
        BiDashboardVersion draft = BiDashboardVersion.draft(
                100L, APP_ID, 10L, 3, "Runtime Dashboard", null, null,
                "bi:dashboard:extra",
                BiDashboardRendererSpec.custom(
                        "SUMMARY_PANEL", "{\"slots\":{\"overview\":\"sales\"}}"),
                io.saasforge.bi.domain.dashboard.DashboardLayout.standard(),
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)),
                701L, NOW);
        return draft.withValidation(new io.saasforge.bi.domain.version.BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(701L, NOW);
    }

    private static BiDashboardVersion withExtraPermission(String permissionCode) {
        BiDashboardVersion draft = BiDashboardVersion.draft(
                101L, APP_ID, 11L, 1, "Hidden", null, null, permissionCode,
                io.saasforge.bi.domain.dashboard.DashboardLayout.standard(),
                List.of(BiDashboardRuntimeFixtures.widget("hidden", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.parameterBinding("hidden", 500L)),
                701L, NOW);
        return draft.withValidation(new io.saasforge.bi.domain.version.BiValidationResult(
                        true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(701L, NOW);
    }

    private static BiDashboardVersion dashboardWithSharedAndIndependentWidgets() {
        return BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(
                        BiDashboardRuntimeFixtures.widget("shared-a", 500L, 0),
                        BiDashboardRuntimeFixtures.widget("shared-b", 500L, 5),
                        BiDashboardRuntimeFixtures.widget("independent", 501L, 10)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(
                        BiDashboardRuntimeFixtures.parameterBinding("shared-a", 500L),
                        BiDashboardRuntimeFixtures.parameterBinding("shared-b", 500L),
                        BiDashboardRuntimeFixtures.parameterBinding("independent", 501L)));
    }

    private static BiDashboardVersion dashboardWithTwoDimensionFilteredWidgets() {
        return BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(
                        BiDashboardRuntimeFixtures.widget("sales-a", 500L, 0),
                        BiDashboardRuntimeFixtures.widget("sales-b", 500L, 5)),
                List.of(
                        BiDashboardRuntimeFixtures.stringFilter("regionA", true),
                        BiDashboardRuntimeFixtures.stringFilter("regionB", true)),
                List.of(
                        BiDashboardRuntimeFixtures.dimensionBinding("regionA", "sales-a", 500L),
                        BiDashboardRuntimeFixtures.dimensionBinding("regionB", "sales-b", 500L)));
    }

    private static BiDatasetLoadResult rows(String region, String amount) {
        return BiDatasetLoadResult.loaded(
                new BiDatasetQueryResult(
                        List.of("region", "amount"),
                        List.of(new BiDatasetRow(BiDashboardRuntimeFixtures.row(region, amount))),
                        NOW.plusSeconds(6)),
                false,
                NOW.plusSeconds(6));
    }
    @org.junit.jupiter.api.BeforeEach
    void supplyExactBatchFixture() {
        org.mockito.Mockito.lenient().when(datasetRepository.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> datasetRepository.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(chartRepository.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> chartRepository.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(dashboardRepository.findPinnedAggregates(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> dashboardRepository.findPinnedAggregate(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semanticRepository.findPinnedDimensions(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semanticRepository.findPinnedDimension(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
        org.mockito.Mockito.lenient().when(semanticRepository.findPinnedMetrics(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyList()))
                .thenAnswer(call -> { Long app = call.getArgument(0); List<Long> ids = call.getArgument(1);
                    return ids.stream().distinct().map(id -> semanticRepository.findPinnedMetric(app, id)).flatMap(java.util.Optional::stream).distinct().toList(); });
    }
}
