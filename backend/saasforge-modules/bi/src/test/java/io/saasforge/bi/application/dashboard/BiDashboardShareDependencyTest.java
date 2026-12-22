package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiQueryShareAuthority;
import io.saasforge.bi.application.port.BiRuntimeLog;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.application.port.BiShareIssuerContextPort;
import io.saasforge.bi.application.port.BiShareQueryAuthorityPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BiDashboardShareDependencyTest {
    private final BiDashboardRepository dashboards = mock(BiDashboardRepository.class);
    private final BiChartRepository charts = mock(BiChartRepository.class);
    private final BiDatasetRepository datasets = mock(BiDatasetRepository.class);
    private final BiSemanticRepository semantics = mock(BiSemanticRepository.class);
    private final BiDatasetLoader loader = mock(BiDatasetLoader.class);
    private final BiPermissionCatalogPort permissions = mock(BiPermissionCatalogPort.class);
    private final BiShareQueryAuthorityPort queries = mock(BiShareQueryAuthorityPort.class);
    private final BiShareIssuerContextPort issuers = mock(BiShareIssuerContextPort.class);
    private final Clock clock = Clock.fixed(BiDashboardRuntimeFixtures.NOW, ZoneOffset.UTC);
    private final SecurityContext issuer = BiDashboardRuntimeFixtures.viewer(
            "bi:dashboard:view", "bi:dashboard:extra", "orders:record:read");
    private final PublishedDashboardQueryService runtime = new PublishedDashboardQueryService(
            dashboards, charts, datasets, semantics, loader, permissions, mock(BiRuntimeLog.class), clock);
    private final BiDashboardShareAuthorityService shares = new BiDashboardShareAuthorityService(
            runtime, charts, datasets, queries, issuers, clock);

    @BeforeEach
    void publishedGraph() {
        var version = BiDashboardRuntimeFixtures.dashboardVersion(
                List.of(BiDashboardRuntimeFixtures.widget("sales", 500L, 0)),
                List.of(BiDashboardRuntimeFixtures.regionFilter(true, null)),
                List.of(BiDashboardRuntimeFixtures.dimensionBinding("sales", 500L),
                        BiDashboardRuntimeFixtures.parameterBinding("sales", 500L)));
        BiDashboardRuntimeFixtures.stubDashboard(dashboards, version);
        BiDashboardRuntimeFixtures.stubClosure(charts, datasets, semantics, 50L, 500L, 20L, 200L);
        when(charts.findPinnedAggregates(eq(1L), any())).thenAnswer(call -> call.<List<Long>>getArgument(1)
                .stream().map(id -> charts.findPinnedAggregate(1L, id)).flatMap(Optional::stream).toList());
        when(datasets.findPinnedAggregates(eq(1L), any())).thenAnswer(call -> call.<List<Long>>getArgument(1)
                .stream().map(id -> datasets.findPinnedAggregate(1L, id)).flatMap(Optional::stream).toList());
        when(semantics.findPinnedDimensions(eq(1L), any())).thenAnswer(call -> call.<List<Long>>getArgument(1)
                .stream().map(id -> semantics.findPinnedDimension(1L, id)).flatMap(Optional::stream).toList());
        when(semantics.findPinnedMetrics(eq(1L), any())).thenAnswer(call -> call.<List<Long>>getArgument(1)
                .stream().map(id -> semantics.findPinnedMetric(1L, id)).flatMap(Optional::stream).toList());
        when(permissions.isEnabled(1L, "bi:dashboard:extra")).thenReturn(true);
        when(queries.capture(issuer, 1200L)).thenReturn(new BiQueryShareAuthority(
                1200L, BiDashboardRuntimeFixtures.QUERY_DIGEST, BiDashboardRuntimeFixtures.SCOPE_DIGEST,
                "f".repeat(64), List.of(new SecurityDataScope("orders", DataScopeType.ALL, null)),
                Set.of("orders:record:read"), Set.of(), Set.of()));
        when(issuers.reload(1L, "platform", 9L, 701L)).thenReturn(issuer);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dataset", "dimension", "metric"})
    void refusesMintingWhenAnExactNativeDependencyIsAlreadyDisabled(String dependency) {
        disable(dependency);

        var runtimeResult = runtime.query(issuer, new BiDashboardQueryCommand(
                "TEST_DASHBOARD", 3, Map.of("region", BiFilterValue.scalar(
                        new BiScalar(BiScalarType.STRING, "HK"))), Set.of(), false));
        assertThat(runtimeResult.widget("sales").status()).isEqualTo(BiWidgetStatus.ERROR);
        assertThat(runtimeResult.widget("sales").errorCode()).isEqualTo("BI_DEPENDENCY_UNAVAILABLE");

        assertThatThrownBy(() -> shares.prepare(issuer, "TEST_DASHBOARD", 3))
                .isInstanceOf(BiRuntimeException.class)
                .extracting(failure -> ((BiRuntimeException) failure).code())
                .isEqualTo("BI_DEPENDENCY_UNAVAILABLE");
        verifyNoInteractions(loader, queries);
    }

    @Test
    void missingRequiredFilterStillAllowsSharingAndWaitsWithoutExecutingSql() {
        var prepared = shares.prepare(issuer, "TEST_DASHBOARD", 3);
        var grant = shares.authorize(reference(prepared.payload()));

        var result = runtime.queryShared(grant,
                new BiDashboardQueryCommand("TEST_DASHBOARD", 3, Map.of(), Set.of(), false), 100L, 3);

        assertThat(result.widget("sales").status()).isEqualTo(BiWidgetStatus.WAITING_INPUT);
        verifyNoInteractions(loader);
    }

    @Test
    void disablingADependencyAfterMintingFailsClosedAndRestoringItRestoresThePinnedLink() {
        var prepared = shares.prepare(issuer, "TEST_DASHBOARD", 3);
        disable("metric");

        assertThatThrownBy(() -> shares.authorize(reference(prepared.payload())))
                .hasMessageContaining("分享已失效");

        when(semantics.findMetric(1L, 40L)).thenReturn(Optional.of(BiDashboardRuntimeFixtures.metric(20L, 400L)));
        assertThat(shares.authorize(reference(prepared.payload())).appId()).isEqualTo(1L);
        verifyNoInteractions(loader);
    }

    @Test
    void permitsExactArchivedDependenciesWithoutFollowingTheirNewPublishedPointers() {
        BiDashboardRuntimeFixtures.stubArchivedClosure(charts, datasets, semantics, 50L, 500L, 20L, 200L);

        assertThat(shares.prepare(issuer, "TEST_DASHBOARD", 3).queries())
                .singleElement().extracting(BiQueryShareAuthority::queryVersionId).isEqualTo(1200L);
        verifyNoInteractions(loader);
    }

    private void disable(String dependency) {
        var now = BiDashboardRuntimeFixtures.NOW;
        switch (dependency) {
            case "dataset" -> when(datasets.find(1L, 20L)).thenReturn(Optional.of(
                    BiDashboardRuntimeFixtures.dataset(20L, 200L).withInstalledState(
                            "Dataset 20", null, 200L, false, 701L, now)));
            case "dimension" -> when(semantics.findDimension(1L, 30L)).thenReturn(Optional.of(
                    BiDashboardRuntimeFixtures.dimension(20L, 300L).withInstalledState(
                            "Region", null, 300L, false, 701L, now)));
            case "metric" -> when(semantics.findMetric(1L, 40L)).thenReturn(Optional.of(
                    BiDashboardRuntimeFixtures.metric(20L, 400L).withInstalledState(
                            "Amount", null, 400L, false, 701L, now)));
            default -> throw new IllegalArgumentException("Unknown dependency");
        }
    }

    private BiDashboardShareAuthorityService.ShareReference reference(Map<String, Object> payload) {
        return new BiDashboardShareAuthorityService.ShareReference(71L, 1L, "platform", 9L, 701L,
                "TEST_DASHBOARD", 100L, 3, BiDashboardRuntimeFixtures.NOW.plusSeconds(600), payload);
    }
}
