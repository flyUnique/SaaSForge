package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.Mockito.when;

final class BiDashboardRuntimeFixtures {

    static final Long APP_ID = 1L;
    static final Long TENANT_ID = 9L;
    static final Long PRINCIPAL_ID = 701L;
    static final Instant NOW = Instant.parse("2026-08-11T12:00:00Z");
    static final String QUERY_DIGEST = "a".repeat(64);
    static final String SOURCE_DIGEST = "b".repeat(64);
    static final String SCOPE_DIGEST = "c".repeat(64);

    private BiDashboardRuntimeFixtures() {
    }

    static SecurityContext viewer(String... permissions) {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(APP_ID, "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, PRINCIPAL_ID, "Viewer", "INTERNAL"),
                Set.of("BI_VIEWER"), Set.of(permissions), List.of(), "trace-dashboard-runtime");
    }

    static BiDashboard dashboard(Long currentVersionId) {
        return new BiDashboard(
                10L, APP_ID, "TEST_DASHBOARD", "Test Dashboard", null,
                currentVersionId, true, true, 1, PRINCIPAL_ID, PRINCIPAL_ID,
                NOW, NOW, 2L);
    }

    static BiDashboardVersion dashboardVersion(
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> bindings
    ) {
        BiDashboardVersion draft = BiDashboardVersion.draft(
                100L, APP_ID, 10L, 3, "Runtime Dashboard", null, null,
                "bi:dashboard:extra", DashboardLayout.standard(), widgets, filters,
                bindings, PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiDashboardVersion dashboardVersionWithDatasetBindings(
            List<BiDashboardWidget> widgets,
            List<BiDashboardFilter> filters,
            List<BiDashboardFilterBinding> bindings,
            List<DatasetParameterBinding> datasetBindings
    ) {
        BiDashboardVersion draft = BiDashboardVersion.draft(
                100L, APP_ID, 10L, 3, "Runtime Dashboard", null, null,
                "bi:dashboard:extra", DashboardLayout.standard(), widgets, filters,
                bindings, PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiDashboardWidget widget(String key, long chartVersionId, int y) {
        return new BiDashboardWidget(key, chartVersionId, 0, y, 6, 4, 2, 1,
                null, true, null);
    }

    static BiDashboardFilter regionFilter(boolean required, BiScalar defaultValue) {
        return new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING,
                DimensionFilterOperator.EQ, required, defaultValue);
    }

    static BiDashboardFilterBinding parameterBinding(String widgetKey, long chartVersionId) {
        return new BiDashboardFilterBinding("region", widgetKey, chartVersionId, null, "region");
    }

    static BiDashboardFilterBinding parameterBinding(
            String widgetKey,
            long chartVersionId,
            String filterKey
    ) {
        return parameterBinding(widgetKey, chartVersionId, filterKey, "region");
    }

    static BiDashboardFilterBinding parameterBinding(
            String widgetKey,
            long chartVersionId,
            String filterKey,
            String parameterName
    ) {
        return new BiDashboardFilterBinding(
                filterKey, widgetKey, chartVersionId, null, parameterName);
    }

    static BiDashboardFilterBinding dimensionBinding(String widgetKey, long chartVersionId) {
        return new BiDashboardFilterBinding("region", widgetKey, chartVersionId, 300L, null);
    }

    static BiDashboardFilterBinding dimensionBinding(
            String filterKey,
            String widgetKey,
            long chartVersionId
    ) {
        return new BiDashboardFilterBinding(filterKey, widgetKey, chartVersionId, 300L, null);
    }

    static BiDashboardFilter stringFilter(String filterKey, boolean required) {
        return new BiDashboardFilter(
                filterKey, filterKey, DimensionValueType.STRING,
                DimensionFilterOperator.EQ, required, null);
    }

    static BiChart chart(long chartId, long chartVersionId) {
        return new BiChart(
                chartId, APP_ID, "CHART_" + chartId, "Chart " + chartId, null,
                chartVersionId, true, PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, 1L);
    }

    static BiChartVersion chartVersion(long chartId, long chartVersionId, long datasetVersionId) {
        BiChartVersion draft = BiChartVersion.draft(
                chartVersionId, APP_ID, chartId, 1, datasetVersionId, BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        300L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(400L, BiChartMetricRole.VALUE, 0)),
                null, null, new BiChartStyle(true, true, false, List.of(), null),
                PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiDataset dataset(long datasetId, long datasetVersionId) {
        return new BiDataset(
                datasetId, APP_ID, "DATASET_" + datasetId, "Dataset " + datasetId,
                null, datasetVersionId, true, PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, 1L);
    }

    static BiDatasetVersion datasetVersion(long datasetId, long datasetVersionId) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                datasetVersionId, APP_ID, datasetId, 1,
                publishedQuery(datasetVersionId),
                List.of(DatasetParameterBinding.viewerFilter(
                        "region", "region", true, null)),
                1000, 30, 180, PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiDatasetVersion datasetVersionWithoutParameters(
            long datasetId,
            long datasetVersionId
    ) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                datasetVersionId, APP_ID, datasetId, 1,
                publishedQueryWithoutParameters(datasetVersionId), List.of(),
                1000, 30, 180, PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiDatasetVersion datasetVersionWithBindings(
            long datasetId,
            long datasetVersionId,
            List<DatasetParameterBinding> bindings
    ) {
        BiDatasetVersion draft = BiDatasetVersion.draft(
                datasetVersionId, APP_ID, datasetId, 1,
                publishedQueryForBindings(datasetVersionId, bindings), bindings,
                1000, 30, 180, PRINCIPAL_ID, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(PRINCIPAL_ID, NOW);
    }

    static BiPublishedQuery publishedQuery(long datasetVersionId) {
        return new BiPublishedQuery(900L + datasetVersionId, "test_query_" + datasetVersionId, 1000L + datasetVersionId, 1, QUERY_DIGEST, 1100L + datasetVersionId, 1200L + datasetVersionId, SOURCE_DIGEST, "{\"properties\":{\"region\":{\"type\":\"string\"}},\"required\":[\"region\"],\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY, SCOPE_DIGEST);
    }

    static BiPublishedQuery publishedQueryWithoutParameters(long datasetVersionId) {
        return new BiPublishedQuery(900L + datasetVersionId, "test_query_" + datasetVersionId, 1000L + datasetVersionId, 1, QUERY_DIGEST, 1100L + datasetVersionId, 1200L + datasetVersionId, SOURCE_DIGEST, "{\"properties\":{},\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY, SCOPE_DIGEST);
    }

    static BiPublishedQuery publishedQueryForBindings(
            long datasetVersionId,
            List<DatasetParameterBinding> bindings
    ) {
        String properties = bindings.stream()
                .map(binding -> "\"" + binding.parameterName()
                        + "\":{\"type\":\"string\"}")
                .reduce((left, right) -> left + "," + right)
                .orElse("");
        String required = bindings.stream()
                .filter(DatasetParameterBinding::required)
                .map(binding -> "\"" + binding.parameterName() + "\"")
                .reduce((left, right) -> left + "," + right)
                .orElse("");
        return new BiPublishedQuery(900L + datasetVersionId, "test_query_" + datasetVersionId, 1000L + datasetVersionId, 1, QUERY_DIGEST, 1100L + datasetVersionId, 1200L + datasetVersionId, SOURCE_DIGEST, "{\"properties\":{" + properties + "},\"required\":["
                        + required + "],\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY, SCOPE_DIGEST);
    }

    static BiDimension dimension(long datasetId, long dimensionVersionId) {
        return new BiDimension(
                30L, APP_ID, datasetId, "REGION", "Region", null,
                dimensionVersionId, true, PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, 1L);
    }

    static BiDimensionVersion dimensionVersion(long datasetId, long datasetVersionId) {
        return new BiDimensionVersion(
                300L, APP_ID, 30L, 1, BiVersionStatus.PUBLISHED, datasetId,
                datasetVersionId, "region", DimensionValueType.STRING,
                DimensionSemanticType.CATEGORY, List.of(), null,
                TemporalSemantics.ISO_V1, List.of(DimensionFilterOperator.EQ),
                null, null, null, "d".repeat(64),
                new BiValidationResult(true, "d".repeat(64), List.of(), NOW),
                new BiVersionAudit(PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, NOW, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, PRINCIPAL_ID), 1L);
    }

    static BiMetric metric(long datasetId, long metricVersionId) {
        return new BiMetric(
                40L, APP_ID, datasetId, "AMOUNT", "Amount", null,
                metricVersionId, true, PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, 1L);
    }

    static BiMetricVersion metricVersion(long datasetId, long datasetVersionId) {
        return new BiMetricVersion(
                400L, APP_ID, 40L, 1, BiVersionStatus.PUBLISHED, datasetId,
                datasetVersionId, "amount", MetricAggregation.SUM,
                DimensionValueType.DECIMAL, null, null, MetricEmptyValuePolicy.ZERO,
                "e".repeat(64),
                new BiValidationResult(true, "e".repeat(64), List.of(), NOW),
                new BiVersionAudit(PRINCIPAL_ID, PRINCIPAL_ID, NOW, NOW, NOW, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, PRINCIPAL_ID), 1L);
    }

    static Map<String, BiScalar> row(String region, String amount) {
        return Map.of(
                "region", new BiScalar(BiScalarType.STRING, region),
                "amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal(amount)));
    }

    static void stubDashboard(
            BiDashboardRepository dashboardRepository,
            BiDashboardVersion version
    ) {
        when(dashboardRepository.findByCode(APP_ID, "TEST_DASHBOARD"))
                .thenReturn(Optional.of(dashboard(version.versionId())));
        when(dashboardRepository.findPinnedAggregate(APP_ID, version.versionId()))
                .thenReturn(Optional.of(version));
    }

    static void stubClosure(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            long chartId,
            long chartVersionId,
            long datasetId,
            long datasetVersionId
    ) {
        when(chartRepository.findPinnedAggregate(APP_ID, chartVersionId))
                .thenReturn(Optional.of(chartVersion(chartId, chartVersionId, datasetVersionId)));
        when(chartRepository.find(APP_ID, chartId))
                .thenReturn(Optional.of(chart(chartId, chartVersionId)));
        when(datasetRepository.findPinnedAggregate(APP_ID, datasetVersionId))
                .thenReturn(Optional.of(datasetVersion(datasetId, datasetVersionId)));
        when(datasetRepository.find(APP_ID, datasetId))
                .thenReturn(Optional.of(dataset(datasetId, datasetVersionId)));
        when(semanticRepository.findPinnedDimension(APP_ID, 300L))
                .thenReturn(Optional.of(dimensionVersion(datasetId, datasetVersionId)));
        when(semanticRepository.findDimension(APP_ID, 30L))
                .thenReturn(Optional.of(dimension(datasetId, 300L)));
        when(semanticRepository.findPinnedMetric(APP_ID, 400L))
                .thenReturn(Optional.of(metricVersion(datasetId, datasetVersionId)));
        when(semanticRepository.findMetric(APP_ID, 40L))
                .thenReturn(Optional.of(metric(datasetId, 400L)));
    }

    static void stubClosureWithoutParameters(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            long chartId,
            long chartVersionId,
            long datasetId,
            long datasetVersionId
    ) {
        when(chartRepository.findPinnedAggregate(APP_ID, chartVersionId))
                .thenReturn(Optional.of(chartVersion(chartId, chartVersionId, datasetVersionId)));
        when(chartRepository.find(APP_ID, chartId))
                .thenReturn(Optional.of(chart(chartId, chartVersionId)));
        when(datasetRepository.findPinnedAggregate(APP_ID, datasetVersionId))
                .thenReturn(Optional.of(datasetVersionWithoutParameters(
                        datasetId, datasetVersionId)));
        when(datasetRepository.find(APP_ID, datasetId))
                .thenReturn(Optional.of(dataset(datasetId, datasetVersionId)));
        when(semanticRepository.findPinnedDimension(APP_ID, 300L))
                .thenReturn(Optional.of(dimensionVersion(datasetId, datasetVersionId)));
        when(semanticRepository.findDimension(APP_ID, 30L))
                .thenReturn(Optional.of(dimension(datasetId, 300L)));
        when(semanticRepository.findPinnedMetric(APP_ID, 400L))
                .thenReturn(Optional.of(metricVersion(datasetId, datasetVersionId)));
        when(semanticRepository.findMetric(APP_ID, 40L))
                .thenReturn(Optional.of(metric(datasetId, 400L)));
    }

    static void stubClosureWithDataset(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            long chartId,
            long chartVersionId,
            long datasetId,
            BiDatasetVersion datasetVersion
    ) {
        when(chartRepository.findPinnedAggregate(APP_ID, chartVersionId))
                .thenReturn(Optional.of(chartVersion(
                        chartId, chartVersionId, datasetVersion.versionId())));
        when(chartRepository.find(APP_ID, chartId))
                .thenReturn(Optional.of(chart(chartId, chartVersionId)));
        when(datasetRepository.findPinnedAggregate(APP_ID, datasetVersion.versionId()))
                .thenReturn(Optional.of(datasetVersion));
        when(datasetRepository.find(APP_ID, datasetId))
                .thenReturn(Optional.of(dataset(datasetId, datasetVersion.versionId())));
        when(semanticRepository.findPinnedDimension(APP_ID, 300L))
                .thenReturn(Optional.of(dimensionVersion(datasetId, datasetVersion.versionId())));
        when(semanticRepository.findDimension(APP_ID, 30L))
                .thenReturn(Optional.of(dimension(datasetId, 300L)));
        when(semanticRepository.findPinnedMetric(APP_ID, 400L))
                .thenReturn(Optional.of(metricVersion(datasetId, datasetVersion.versionId())));
        when(semanticRepository.findMetric(APP_ID, 40L))
                .thenReturn(Optional.of(metric(datasetId, 400L)));
    }

    static void stubArchivedClosure(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository,
            long chartId,
            long chartVersionId,
            long datasetId,
            long datasetVersionId
    ) {
        BiChartVersion chartVersion = chartVersion(
                chartId, chartVersionId, datasetVersionId).archive(7L, NOW.plusSeconds(1));
        when(chartRepository.findPinnedAggregate(APP_ID, chartVersionId))
                .thenReturn(Optional.of(chartVersion));
        when(chartRepository.find(APP_ID, chartId))
                .thenReturn(Optional.of(chart(chartId, chartVersionId + 1)));
        BiDatasetVersion datasetVersion = datasetVersion(
                datasetId, datasetVersionId).archive(7L, NOW.plusSeconds(1));
        when(datasetRepository.findPinnedAggregate(APP_ID, datasetVersionId))
                .thenReturn(Optional.of(datasetVersion));
        when(datasetRepository.find(APP_ID, datasetId))
                .thenReturn(Optional.of(dataset(datasetId, datasetVersionId + 1)));
        when(semanticRepository.findPinnedDimension(APP_ID, 300L))
                .thenReturn(Optional.of(dimensionVersion(
                        datasetId, datasetVersionId).archive(7L, NOW.plusSeconds(1))));
        when(semanticRepository.findDimension(APP_ID, 30L))
                .thenReturn(Optional.of(dimension(datasetId, 301L)));
        when(semanticRepository.findPinnedMetric(APP_ID, 400L))
                .thenReturn(Optional.of(metricVersion(
                        datasetId, datasetVersionId).archive(7L, NOW.plusSeconds(1))));
        when(semanticRepository.findMetric(APP_ID, 40L))
                .thenReturn(Optional.of(metric(datasetId, 401L)));
    }
}
