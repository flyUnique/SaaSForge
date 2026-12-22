package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.APP_ID;
import static io.saasforge.bi.application.dashboard.BiDashboardRuntimeFixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiDashboardConcurrencyTest {

    @Test
    void requestNeverRunsMoreThanFourUniqueDatasetsAtOnce() throws Exception {
        BiDashboardRepository dashboardRepository = mock(BiDashboardRepository.class);
        BiChartRepository chartRepository = mock(BiChartRepository.class);
        BiDatasetRepository datasetRepository = mock(BiDatasetRepository.class);
        BiSemanticRepository semanticRepository = mock(BiSemanticRepository.class);
        BiPermissionCatalogPort permissionCatalog = mock(BiPermissionCatalogPort.class);
        BiRuntimeLog runtimeLog = mock(BiRuntimeLog.class);
        int unique = 8;
        BiDashboardVersion version = dashboardWithUniqueDatasets(unique);
        BiDashboardRuntimeFixtures.stubDashboard(dashboardRepository, version);
        when(chartRepository.findPinnedAggregates(eq(APP_ID), anyList()))
                .thenCallRealMethod();
        when(datasetRepository.findPinnedAggregates(eq(APP_ID), anyList()))
                .thenCallRealMethod();
        when(semanticRepository.findPinnedDimensions(eq(APP_ID), anyList()))
                .thenCallRealMethod();
        when(semanticRepository.findPinnedMetrics(eq(APP_ID), anyList()))
                .thenCallRealMethod();
        for (int index = 0; index < unique; index++) {
            BiDashboardRuntimeFixtures.stubClosure(
                    chartRepository, datasetRepository, semanticRepository,
                    50L + index, 500L + index, 20L + index, 200L + index);
        }
        when(permissionCatalog.isEnabled(APP_ID, "bi:dashboard:extra")).thenReturn(true);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        CountDownLatch firstFourEntered = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        BiDatasetLoader loader = (context, plan, forceRefresh) -> {
            int current = active.incrementAndGet();
            maxActive.accumulateAndGet(current, Math::max);
            seen.add(plan.datasetVersion().versionId());
            firstFourEntered.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            } finally {
                active.decrementAndGet();
            }
            return BiDatasetLoadResult.loaded(
                    new BiDatasetQueryResult(
                            List.of("region", "amount"),
                            List.of(new BiDatasetRow(BiDashboardRuntimeFixtures.row(
                                    "HK", String.valueOf(plan.datasetVersion().versionId())))),
                            NOW.plusSeconds(1)),
                    false,
                    NOW.plusSeconds(1));
        };
        PublishedDashboardQueryService service = new PublishedDashboardQueryService(
                dashboardRepository, chartRepository, datasetRepository, semanticRepository,
                loader, permissionCatalog, runtimeLog,
                Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC));

        ExecutorService requestExecutor = Executors.newSingleThreadExecutor();
        Future<BiDashboardQueryResult> query = requestExecutor.submit(() -> service.query(
                BiDashboardRuntimeFixtures.viewer(
                        "bi:dashboard:view", "bi:dashboard:extra"),
                new BiDashboardQueryCommand(
                        "TEST_DASHBOARD", 3, viewerFilters(),
                        Set.of(), false)));
        try {
            boolean entered = firstFourEntered.await(2, TimeUnit.SECONDS);
            if (!entered && query.isDone()) {
                assertThat(query.get(5, TimeUnit.SECONDS).widgets())
                        .as("query completed before four dataset loaders entered")
                        .hasSize(unique)
                        .allSatisfy(widget -> assertThat(widget.status())
                                .isEqualTo(BiWidgetStatus.SUCCESS));
            }
            assertThat(entered).as("first four dataset loaders entered").isTrue();
            assertThat(maxActive.get()).isEqualTo(4);
            assertThat(seen).hasSize(4);
            release.countDown();
            BiDashboardQueryResult result = query.get(5, TimeUnit.SECONDS);

            assertThat(result.widgets()).hasSize(unique)
                    .allSatisfy(widget -> assertThat(widget.status())
                            .isEqualTo(BiWidgetStatus.SUCCESS));
            assertThat(maxActive.get()).isEqualTo(4);
            assertThat(seen).containsExactlyInAnyOrder(
                    200L, 201L, 202L, 203L, 204L, 205L, 206L, 207L);
            assertThat(active.get()).isZero();
        } finally {
            release.countDown();
            requestExecutor.shutdownNow();
            assertThat(requestExecutor.awaitTermination(5, TimeUnit.SECONDS))
                    .as("dashboard query executor terminated").isTrue();
        }
    }

    private static BiDashboardVersion dashboardWithUniqueDatasets(int count) {
        List<BiDashboardWidget> widgets = new ArrayList<>();
        List<io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding> bindings =
                new ArrayList<>();
        for (int index = 0; index < count; index++) {
            String widgetKey = "w" + index;
            long chartVersionId = 500L + index;
            widgets.add(BiDashboardRuntimeFixtures.widget(widgetKey, chartVersionId, index * 5));
            bindings.add(BiDashboardRuntimeFixtures.parameterBinding(widgetKey, chartVersionId));
        }
        return BiDashboardRuntimeFixtures.dashboardVersion(
                widgets,
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                bindings);
    }

    private static Map<String, BiFilterValue> viewerFilters() {
        Map<String, BiFilterValue> filters = new LinkedHashMap<>();
        filters.put("region", BiFilterValue.scalar(new BiScalar(BiScalarType.STRING, "HK")));
        return filters;
    }
}
