package io.saasforge.app.metadatarelease.adapter;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BiCompleteMetadataContributorTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-03T14:00:00Z"), ZoneOffset.UTC);

    @Test
    void dimensionExportUsesQualifiedIdentityExactDatasetAndAllTimeSemantics() throws Exception {
        var service = mock(BiDimensionInstallationService.class);
        var datasets = mock(BiDatasetMetadataContributor.class);
        var content = new BiPortableContent.Dimension(new BiPortableContent.Parent("DAY", "分析日期", "完整日期语义", false), 7,
                new BiPortableContent.Reference("BI_DATASET_VERSION", "SALES", 4), "day", DimensionValueType.DATETIME,
                DimensionSemanticType.TIME, List.of(TimeGranularity.MONTH), "Asia/Shanghai", TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ, DimensionFilterOperator.BETWEEN), "未提供", "yyyy-MM", "DESC");
        var dependencyKey = new ArtifactKey("BI_DATASET_VERSION", "APP", "app-a", null, "SALES");
        var dependency = artifact(dependencyKey, "4");
        when(service.exportExact(any(), any(io.saasforge.metadata.installation.NativeMetadataSelection.class))).thenReturn(content);
        when(datasets.exportDependency(any(), any())).thenAnswer(call -> {
            ArtifactRef requested = call.getArgument(1);
            assertThat(requested.key()).isEqualTo(dependencyKey);
            assertThat(requested.version()).isEqualTo("4");
            return dependency;
        });
        when(datasets.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(4))).thenReturn(dependency);
        var contributor = new BiDimensionMetadataContributor(service, datasets, json, new tools.jackson.databind.json.JsonMapper(), clock);
        var key = new ArtifactKey("BI_DIMENSION", "APP", "app-a", null, "SALES.DAY");
        var exported = contributor.export(access(), new ExportRequest(key, 9_007_199_254_740_993L, "source"));

        assertThat(exported.dependencies()).containsExactly(dependency.ref());
        assertThat(exported.ref().key()).isEqualTo(key);
        assertThat(exported.ref().version()).isEqualTo("7");
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(exported.payloadJson(), BiPortableContent.Dimension.class)).isEqualTo(content);
        assertThat(exported.payloadJson()).doesNotContain("9007199254740993", "actorId", "appId");
        assertThatThrownBy(() -> contributor.export(access(), new ExportRequest(
                new ArtifactKey("BI_DIMENSION", "APP", "other-app", null, "SALES.DAY"), 1L, "source")))
                .hasMessageContaining("SCOPE_MISMATCH");
        assertThatThrownBy(() -> contributor.export(access(), new ExportRequest(
                new ArtifactKey("BI_DIMENSION", "APP", "app-a", null, "DAY"), 1L, "source")))
                .hasMessageContaining("IDENTITY_MISMATCH");
    }

    @Test
    void chartExportPreservesRolesSortStyleAndEachExactSemanticReference() throws Exception {
        var service = mock(io.saasforge.bi.application.release.BiChartInstallationService.class);
        var datasets = mock(BiDatasetMetadataContributor.class);
        var dimensions = mock(BiDimensionMetadataContributor.class);
        var metrics = mock(BiMetricMetadataContributor.class);
        var dataset = new BiPortableContent.Reference("BI_DATASET_VERSION", "SALES", 4);
        var dimension = new BiPortableContent.Reference("BI_DIMENSION", "SALES.DAY", 7);
        var metric = new BiPortableContent.Reference("BI_METRIC_VERSION", "SALES.TOTAL", 9);
        var content = new BiPortableContent.Chart(new BiPortableContent.Parent("TREND", "月度趋势", "完整排序", true), 12, dataset,
                io.saasforge.bi.domain.chart.BiChartType.LINE,
                List.of(new BiPortableContent.DimensionBinding(dimension, io.saasforge.bi.domain.chart.BiChartDimensionRole.CATEGORY, 0, TimeGranularity.MONTH)),
                List.of(new BiPortableContent.MetricBinding(metric, io.saasforge.bi.domain.chart.BiChartMetricRole.VALUE, 0)),
                new io.saasforge.bi.domain.chart.BiChartSort(io.saasforge.bi.domain.chart.BiChartSortTarget.METRIC, 0,
                        io.saasforge.bi.domain.chart.BiSortDirection.DESC, io.saasforge.bi.domain.chart.BiNullOrder.LAST),
                20, io.saasforge.bi.domain.chart.BiChartStyle.defaults());
        var dataArtifact = artifact(key(dataset), "4");
        var dimensionArtifact = artifact(key(dimension), "7");
        var metricArtifact = artifact(key(metric), "9");
        when(service.exportExact(any(), any(io.saasforge.metadata.installation.NativeMetadataSelection.class))).thenReturn(content);
        when(datasets.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(4))).thenReturn(dataArtifact);
        when(dimensions.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(7))).thenReturn(dimensionArtifact);
        when(metrics.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(9))).thenReturn(metricArtifact);
        var contributor = new BiChartMetadataContributor(service, datasets, dimensions, metrics, json, new tools.jackson.databind.json.JsonMapper(), clock);
        var exported = contributor.export(access(), new ExportRequest(new ArtifactKey("BI_CHART", "APP", "app-a", null, "TREND"), 99L, "source"));

        assertThat(exported.dependencies()).containsExactlyInAnyOrder(dataArtifact.ref(), dimensionArtifact.ref(), metricArtifact.ref());
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(exported.payloadJson(), BiPortableContent.Chart.class)).isEqualTo(content);
    }

    @Test
    void dashboardExportDeduplicatesChartsWithoutLosingFiltersRendererOrNavigation() throws Exception {
        var service = mock(io.saasforge.bi.application.release.BiDashboardInstallationService.class);
        var charts = mock(BiChartMetadataContributor.class);
        var dimensions = mock(BiDimensionMetadataContributor.class);
        var chart = new BiPortableContent.Reference("BI_CHART", "TREND", 12);
        var dimension = new BiPortableContent.Reference("BI_DIMENSION", "SALES.DAY", 7);
        var content = new BiPortableContent.Dashboard(new BiPortableContent.Parent("BOARD", "月度看板", "父说明", false), 13,
                false, 17, "分析标题", "副标题", "完整说明", "bi:dashboard:view",
                io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec.custom("ANALYSIS", "{\"slots\":{\"main\":\"trend\"}}"),
                12, 48, 16,
                List.of(new BiPortableContent.Widget("trend", chart, 0, 0, 12, 6, 4, 3, "图表标题", true, 120)),
                List.of(new BiPortableContent.Filter("month", "月份", DimensionValueType.DATETIME, DimensionFilterOperator.EQ, false,
                        new BiPortableContent.Scalar(io.saasforge.bi.application.port.BiScalarType.INSTANT, "2026-10-03T14:00:00.123456789Z"))),
                List.of(new BiPortableContent.FilterBinding("month", "trend", chart, dimension, null)));
        var chartArtifact = artifact(key(chart), "12");
        var dimensionArtifact = artifact(key(dimension), "7");
        when(service.exportExact(any(), any(io.saasforge.metadata.installation.NativeMetadataSelection.class))).thenReturn(content);
        when(charts.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(12))).thenReturn(chartArtifact);
        when(dimensions.exportIdentity(any(), any(), any(), org.mockito.ArgumentMatchers.eq(7))).thenReturn(dimensionArtifact);
        var contributor = new BiDashboardMetadataContributor(service, charts, dimensions, rendererCatalog("v1"), json, new tools.jackson.databind.json.JsonMapper(), clock);
        var exported = contributor.export(access(), new ExportRequest(new ArtifactKey("BI_DASHBOARD", "APP", "app-a", null, "BOARD"), 100L, "source"));

        assertThat(exported.dependencies()).containsExactlyInAnyOrder(chartArtifact.ref(), dimensionArtifact.ref());
        assertThat(new tools.jackson.databind.json.JsonMapper().readValue(exported.payloadJson(), BiPortableContent.Dashboard.class)).isEqualTo(content);
        assertThat(exported.payloadJson()).contains("123456789Z");
        var input = new io.saasforge.metadatarelease.core.model.MetadataValidationInput(exported, java.util.Map.of(), java.util.Map.of());
        var scope = new io.saasforge.metadatarelease.core.model.InstallScope(access(), 101L, 1);
        var missing = new BiDashboardMetadataContributor(service, charts, dimensions,
                new io.saasforge.bi.application.dashboard.RegisteredBiDashboardRenderers(List.of()), json, new tools.jackson.databind.json.JsonMapper(), clock);
        assertThat(missing.validate(scope, input).issues()).extracting("code").contains("BI_RELEASE_RENDERER_UNAVAILABLE");
        var drifted = new BiDashboardMetadataContributor(service, charts, dimensions, rendererCatalog("v2"), json, new tools.jackson.databind.json.JsonMapper(), clock);
        assertThat(drifted.validate(scope, input).issues()).extracting("code").contains("BI_RELEASE_CAPABILITY_MISMATCH");
        assertThat(exported.capabilities()).singleElement().satisfies(requirement -> {
            assertThat(requirement.kind()).isEqualTo("BI_DASHBOARD_RENDERER_FRONTEND");
            assertThat(requirement.code()).isEqualTo("ANALYSIS");
            assertThat(requirement.contractVersion()).isEqualTo("v1");
            assertThat(requirement.contractDigest()).matches("[0-9a-f]{64}");
        });
    }

    private static io.saasforge.bi.application.port.BiDashboardRendererCatalogPort rendererCatalog(String version) {
        return new io.saasforge.bi.application.dashboard.RegisteredBiDashboardRenderers(List.of(
                new io.saasforge.bi.application.port.BiDashboardRendererDefinition("ANALYSIS", version,
                        java.util.Map.of("main", true), java.util.Map.of())));
    }

    private static ArtifactKey key(BiPortableContent.Reference source) {
        return new ArtifactKey(source.resourceType(), "APP", "app-a", null, source.resourceCode());
    }

    private PortableArtifact artifact(ArtifactKey key, String revision) {
        String payload = "{}";
        String digest = json.artifactDigest(key, "source", revision, 3, payload, List.of(), List.of(), List.of(), List.of());
        return new PortableArtifact(new ArtifactRef(key, "source", revision, digest), 3, payload, List.of(), List.of(), List.of(), List.of());
    }

    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "tenant-a", "INTERNAL", "Tenant A", 1L),
                new AppContext(21L, "app-a", "App A", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"), Set.of(),
                Set.of("metadata-release:export"), List.of(), "trace-release");
        return new ReleaseAccess(21L, "app-a", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
