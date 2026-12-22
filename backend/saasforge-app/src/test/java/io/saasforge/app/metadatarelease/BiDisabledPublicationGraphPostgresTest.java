package io.saasforge.app.metadatarelease;

import io.saasforge.bi.application.chart.BiChartApplicationService;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.application.release.BiChartInstallationService;
import io.saasforge.bi.application.release.BiDashboardInstallationService;
import io.saasforge.bi.application.release.BiDimensionInstallationService;
import io.saasforge.bi.application.release.BiNativeApplicationService;
import io.saasforge.bi.application.release.BiNativeDependency;
import io.saasforge.bi.application.release.BiPortableContent;
import io.saasforge.bi.application.release.BiPreparedDependency;
import io.saasforge.bi.application.release.BiPublicationDisposition;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.application.release.ReportMetadataReleaseService;
import io.saasforge.reporting.application.release.ReportNativeApplicationService;
import io.saasforge.reporting.application.release.ReportPublicationDisposition;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiDisabledPublicationGraphPostgresTest extends MetadataApplicationPostgresFixture {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    @Autowired BiNativeApplicationService nativeBi;
    @Autowired BiDimensionInstallationService nativeDimensions;
    @Autowired BiChartInstallationService nativeCharts;
    @Autowired BiDashboardInstallationService nativeDashboards;
    @Autowired BiChartApplicationService chartAuthor;
    @Autowired PublishedDashboardQueryService dashboardViewer;
    @Autowired ReportNativeApplicationService nativeReports;
    @Autowired ReportDefinitionApplicationService reportAuthor;

    @ParameterizedTest
    @ValueSource(longs = {1, 2})
    void publishesDisabledGraphAsNonExecutableContentWithoutAcceptingWithdrawnDependencies(long appId) {
        var fixture = install(appId, 100_090_000L + appId * 10_000, "disabled_graph_" + appId);
        var preparedQuery = exchangeCandidates.findByVersion(new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.APP, appId, null),
                io.saasforge.dataexchange.application.common.ExchangeResourceType.QUERY, fixture.versionIds()[0]).orElseThrow();
        transactions.executeWithoutResult(status -> exchangeFinalizer.finalizeApprovedCandidate(context(appId), preparedQuery.ref(),
                preparedQuery.subjectDigest(), exchangeFinalizer.inspect(context(appId), preparedQuery.ref()),
                io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition.CURRENT, false));
        var query = queries.findAppSharedVersion(appId, preparedQuery.ref().versionId()).orElseThrow();
        var datasetSource = bi.installedDatasetContent(context(appId), fixture.installationId(), fixture.versionIds()[1]);
        var datasetContent = new BiPortableContent.Dataset(disabled(datasetSource.parent()), datasetSource.sourceRevision(),
                datasetSource.query(), datasetSource.parameterSchema(), datasetSource.outputSchema(), datasetSource.parameterBindings(),
                datasetSource.dataScopeResourceCode(), datasetSource.dataScopeEnforcement(), datasetSource.securityContractDigest(),
                datasetSource.maxRows(), datasetSource.timeoutSeconds(), datasetSource.cacheTtlSeconds());
        var datasetRef = reference(fixture, "1");
        var datasetCandidate = bi.sealDataset(context(appId), datasetContent, fixture.versionIds()[0], datasetRef, access(context(appId).appId()).requireExecutionFence());
        var dataset = transactions.execute(status -> nativeBi.finalizeDataset(context(appId), datasetRef, datasetCandidate.versionId(),
                query.versionId(), BiDependencySelection.CURRENT, nativeBi.inspectDataset(context(appId), datasetCandidate.datasetId()),
                BiPublicationDisposition.CURRENT, false, null));
        var datasetIdentity = new BiPortableContent.Reference("BI_DATASET_VERSION", datasetContent.parent().code(), datasetContent.sourceRevision());
        var metricSource = bi.installedMetricContent(context(appId), fixture.installationId(), fixture.versionIds()[2]);
        var metricContent = new BiPortableContent.Metric(disabled(metricSource.parent()), metricSource.sourceRevision(), datasetIdentity,
                metricSource.sourceColumn(), metricSource.aggregation(), metricSource.resultType(), metricSource.displayFormat(),
                metricSource.currencyOrUnit(), metricSource.emptyValuePolicy());
        var metricRef = reference(fixture, "2");
        var metricCandidate = bi.sealMetric(context(appId), metricContent, datasetCandidate.versionId(), metricRef, access(context(appId).appId()).requireExecutionFence());
        var metric = transactions.execute(status -> nativeBi.finalizeMetric(context(appId), metricRef, metricCandidate.versionId(),
                dataset.version().versionId(), BiDependencySelection.CURRENT, nativeBi.inspectMetric(context(appId), metricCandidate.metricId()),
                BiPublicationDisposition.CURRENT, false, null));
        var dimensionContent = new BiPortableContent.Dimension(new BiPortableContent.Parent("GROUP", "分组", null, false), 1,
                datasetIdentity, "amount", DimensionValueType.DECIMAL, DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ), "无", "0.00", "ASC");
        var dimensionRef = reference(fixture, "3");
        var dimensionCandidate = nativeDimensions.prepareInstallation(context(appId), dimensionRef, dimensionContent,
                datasetRef, datasetCandidate.versionId(), TEST_EXECUTION_FENCE);
        var dimensionHead = nativeDimensions.inspectHead(context(appId), dimensionCandidate.dimensionId());
        var dimension = transactions.execute(status -> nativeDimensions.finalizeInstallation(context(appId), dimensionRef,
                dimensionCandidate.versionId(), new BiDimensionInstallationService.NativeDatasetSelection(dataset.version().versionId(),
                        BiDependencySelection.CURRENT), dimensionHead, BiPublicationDisposition.CURRENT, false, null));
        var dimensionIdentity = new BiPortableContent.Reference("BI_DIMENSION", datasetContent.parent().code() + ".GROUP", 1);
        var metricIdentity = new BiPortableContent.Reference("BI_METRIC_VERSION", datasetContent.parent().code() + "." + metricContent.parent().code(),
                metricContent.sourceRevision());
        var chartContent = new BiPortableContent.Chart(new BiPortableContent.Parent("DISABLED_CHART", "停用图表", null, false), 1,
                datasetIdentity, BiChartType.BAR, List.of(new BiPortableContent.DimensionBinding(dimensionIdentity, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiPortableContent.MetricBinding(metricIdentity, BiChartMetricRole.VALUE, 0)), null, 20, BiChartStyle.defaults());
        var chartRef = reference(fixture, "4");
        var chartCandidate = nativeCharts.prepareInstallation(context(appId), chartRef, chartContent, List.of(
                new BiPreparedDependency(datasetIdentity, datasetRef, datasetCandidate.versionId()),
                new BiPreparedDependency(dimensionIdentity, dimensionRef, dimensionCandidate.versionId()),
                new BiPreparedDependency(metricIdentity, metricRef, metricCandidate.versionId())), TEST_EXECUTION_FENCE);
        var nativeProviders = List.of(new BiNativeDependency(datasetIdentity, dataset.version().versionId()),
                new BiNativeDependency(dimensionIdentity, dimension.version().versionId()), new BiNativeDependency(metricIdentity, metric.version().versionId()));
        var chartHead = nativeCharts.inspectHead(context(appId), chartCandidate.chartId());
        var chart = transactions.execute(status -> nativeCharts.finalizeInstallation(context(appId), chartRef, chartCandidate.versionId(),
                nativeProviders, chartHead, BiPublicationDisposition.CURRENT, false, null));
        var chartIdentity = new BiPortableContent.Reference("BI_CHART", chartContent.parent().code(), 1);
        var dashboardContent = new BiPortableContent.Dashboard(new BiPortableContent.Parent("DISABLED_DASHBOARD", "停用看板", null, false),
                1, false, 10, "停用内容", null, null, null, BiDashboardRendererSpec.grid(), 12, 48, 16,
                List.of(new BiPortableContent.Widget("main", chartIdentity, 0, 0, 12, 4, 6, 2, null, true, 120)), List.of(), List.of());
        var dashboardRef = reference(fixture, "5");
        var dashboardCandidate = nativeDashboards.prepareInstallation(context(appId), dashboardRef, dashboardContent,
                List.of(new BiPreparedDependency(chartIdentity, chartRef, chartCandidate.versionId())), TEST_EXECUTION_FENCE);
        var dashboard = transactions.execute(status -> nativeDashboards.finalizeInstallation(context(appId), dashboardRef,
                dashboardCandidate.versionId(), List.of(new BiNativeDependency(chartIdentity, chart.version().versionId())),
                nativeDashboards.inspectHead(context(appId), dashboardCandidate.dashboardId()), BiPublicationDisposition.CURRENT, false, null));
        assertThat(List.of(dataset.after().enabled(), metric.after().enabled(), dimension.after().enabled(), chart.after().enabled(), dashboard.after().enabled()))
                .containsOnly(false);
        assertThat(nativeCharts.validateNative(context(appId), chart.version().versionId(), BiDependencySelection.CURRENT).valid()).isTrue();
        assertThat(nativeDashboards.validateNative(context(appId), dashboard.version().versionId(), BiDependencySelection.CURRENT).valid()).isTrue();
        assertThat(nativeCharts.exportExact(context(appId), chartContent.parent().code(), chart.version().revisionNo()).parent().enabled()).isFalse();
        assertThatThrownBy(() -> dashboardViewer.getPublished(context(appId), dashboardContent.parent().code())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> chartAuthor.enable(context(appId), chartCandidate.chartId(), chart.after().versionNo())).isInstanceOf(RuntimeException.class);
        var originalReport = versions.findInstalled(appId, fixture.installationId(), fixture.versionIds()[3]).orElseThrow();
        var reportParent = reportReleases.installedParent(context(appId), fixture.installationId(), originalReport.id());
        var reportRef = reference(fixture, "6");
        var compilation = compiler.compileForInstallation(context(appId), originalReport.payload(), fixture.installationId());
        var reportCandidate = reportReleases.seal(context(appId), new ReportMetadataReleaseService.ParentContent(
                reportParent.code(), reportParent.name(), reportParent.description(), false), originalReport.payload(), reportRef,
                "disabled-report", new ReportMetadataReleaseService.CompilerContract(compilation.plan().compilerVersion(),
                        compilation.plan().schemaVersion()), compilation.dependencies(), access(context(appId).appId()).requireExecutionFence());
        var reportProviders = List.of(new ReportNativeApplicationService.NativeDependency("BI_DATASET_VERSION", fixture.versionIds()[1],
                        dataset.version().datasetId(), dataset.version().versionId(), dataset.version().contentDigest(), ReportDependencySelections.Selection.CURRENT),
                new ReportNativeApplicationService.NativeDependency("BI_METRIC_VERSION", fixture.versionIds()[2], metric.version().metricId(),
                        metric.version().versionId(), metric.version().contentDigest(), ReportDependencySelections.Selection.CURRENT));
        var report = transactions.execute(status -> nativeReports.finalizeInstallation(context(appId), reportRef, reportCandidate.id(),
                reportProviders, nativeReports.inspect(context(appId), fixture.reportId()), ReportPublicationDisposition.CURRENT, null, false));
        transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId), report.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT));
        assertThat(report.after().enabled()).isFalse();
        assertThat(reportReleases.export(context(appId), report.version().id()).parent().enabled()).isFalse();
        assertThatThrownBy(() -> reportAuthor.enable(context(appId), new ReportDefinitionApplicationService.EnableReportCommand(
                fixture.reportId(), report.after().versionNo()))).isInstanceOf(RuntimeException.class);
        transactions.executeWithoutResult(status -> {
            var restored = nativeDimensions.restoreInstallation(context(appId), dimension.after(), dimensionHead);
            nativeDimensions.withdrawInstallation(context(appId), dimensionRef, dimension.version().versionId(), restored, "安全撤销");
        });
        assertThat(nativeCharts.validateNative(context(appId), chart.version().versionId(), BiDependencySelection.CURRENT).valid()).isFalse();
        transactions.executeWithoutResult(status -> {
            nativeBi.restoreMetric(context(appId), metric.after(), metric.before());
            nativeBi.withdrawMetric(context(appId), metricRef, metric.version().versionId(),
                    nativeBi.inspectMetric(context(appId), metric.version().metricId()), "安全撤销停用报表依赖");
        });
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> nativeReports.validatePublication(context(appId), report.version().id(), io.saasforge.reporting.application.release.ReportPublicationDisposition.CURRENT)))
                .hasMessageContaining("dependency is unavailable");
        assertThatThrownBy(() -> reportReleases.export(context(appId), report.version().id()))
                .hasMessageContaining("dependency is unavailable");
    }

    private static BiPortableContent.Parent disabled(BiPortableContent.Parent parent) {
        return new BiPortableContent.Parent(parent.code(), parent.name(), parent.description(), false);
    }

    private static NativeInstallationReference reference(Fixture fixture, String digit) {
        return new NativeInstallationReference(fixture.installationId(), 1, digit.repeat(64));
    }
}
