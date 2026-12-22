package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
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
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dashboard.DashboardLayout;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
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

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;

final class BiDashboardFixtures {

    static final Instant NOW = Instant.parse("2026-08-11T10:00:00Z");

    private BiDashboardFixtures() {
    }

    static BiDashboardApplicationService.CreateCommand createCommand() {
        return createCommand(BiDashboardRendererSpec.grid());
    }

    static BiDashboardApplicationService.CreateCommand createCommand(
            BiDashboardRendererSpec rendererSpec
    ) {
        return new BiDashboardApplicationService.CreateCommand(
                "SALES_DASH", "Sales Dashboard", null, "Sales", null, null, null,
                rendererSpec, DashboardLayout.standard(), List.of(widget()), List.of(filter()),
                List.of(binding()));
    }

    static BiDashboard dashboard(
            Long currentVersionId,
            boolean enabled,
            boolean isDefault,
            long versionNo
    ) {
        return new BiDashboard(
                10L, 1L, "SALES_DASH", "Sales Dashboard", null, currentVersionId,
                enabled, isDefault, 0, 701L, 701L, NOW, NOW, versionNo);
    }

    static BiDashboardVersion validatedDraft() {
        return validatedDraft(BiDashboardRendererSpec.grid());
    }

    static BiDashboardVersion validatedDraft(BiDashboardRendererSpec rendererSpec) {
        BiDashboardVersion draft = BiDashboardVersion.draft(
                100L, 1L, 10L, 1, "Sales", null, null, null,
                rendererSpec, DashboardLayout.standard(), List.of(widget()),
                List.of(filter()), List.of(binding()), 701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW);
    }

    static BiDashboardVersion publishedDashboard() {
        return validatedDraft().publish(701L, NOW);
    }

    static BiDashboardVersion persistedPublishedDashboard() {
        return persistedPublishedDashboard(NOW);
    }

    static BiDashboardVersion persistedPublishedDashboard(Instant publishedAt) {
        BiDashboardVersion published = publishedDashboard();
        BiVersionAudit audit = new BiVersionAudit(published.audit().createdBy(), published.audit().publishedBy(), published.audit().createdAt(), publishedAt, publishedAt, io.saasforge.bi.domain.version.BiMaintenanceActorType.SYS_USER, published.audit().publishedBy());
        return new BiDashboardVersion(
                published.versionId(), published.appId(), published.dashboardId(),
                published.revisionNo(), published.status(), published.title(),
                published.subtitle(), published.description(), published.viewPermissionCode(),
                published.gridColumns(), published.rowHeight(), published.gridGap(),
                published.widgets(), published.filters(), published.filterBindings(),
                published.contentDigest(), published.validation(), audit,
                published.versionNo() + 1L);
    }

    static BiChart chart() {
        return new BiChart(50L, 1L, "SALES_CHART", "Sales Chart", null, 500L,
                true, 701L, 701L, NOW, NOW, 0L);
    }

    static BiChartVersion publishedChart() {
        BiChartVersion draft = BiChartVersion.draft(
                500L, 1L, 50L, 1, 200L, BiChartType.BAR,
                List.of(new BiChartDimensionBinding(
                        300L, BiChartDimensionRole.CATEGORY, 0, null)),
                List.of(new BiChartMetricBinding(400L, BiChartMetricRole.VALUE, 0)),
                null, null, new BiChartStyle(true, true, false, List.of(), null),
                701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(701L, NOW);
    }

    static BiDataset dataset() {
        return new BiDataset(20L, 1L, "SALES", "Sales", null, 200L, true,
                701L, 701L, NOW, NOW, 0L);
    }

    static BiDatasetVersion datasetVersion() {
        BiPublishedQuery query = new BiPublishedQuery(900L, "test_bi_query", 901L, 1, "a".repeat(64), 902L, 903L, "b".repeat(64), "{\"properties\":{},\"type\":\"object\"}", "[{\"name\":\"region\",\"type\":\"string\"},{\"name\":\"amount\",\"type\":\"decimal\"}]", 1000, 30, "orders", BiDataScopeEnforcement.DATABASE_POLICY, "c".repeat(64));
        BiDatasetVersion draft = BiDatasetVersion.draft(
                200L, 1L, 20L, 1, query, List.of(), 1000, 5, 180, 701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW).publish(701L, NOW);
    }

    static BiDimension dimension() {
        return new BiDimension(30L, 1L, 20L, "REGION", "Region", null, 300L,
                true, 701L, 701L, NOW, NOW, 0L);
    }

    static BiDimensionVersion dimensionVersion() {
        var draft = BiDimensionVersion.draft(
                300L, 1L, 30L, 1, 20L, 200L,
                "region", DimensionValueType.STRING, DimensionSemanticType.CATEGORY,
                List.of(), null, TemporalSemantics.ISO_V1,
                List.of(DimensionFilterOperator.EQ), null, null, null,
                701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW)
                .publish(701L, NOW);
    }

    static BiMetric metric() {
        return new BiMetric(40L, 1L, 20L, "SALES", "Sales", null, 400L,
                true, 701L, 701L, NOW, NOW, 0L);
    }

    static BiMetricVersion metricVersion() {
        var draft = BiMetricVersion.draft(
                400L, 1L, 40L, 1, 20L, 200L,
                "amount", MetricAggregation.SUM, DimensionValueType.DECIMAL,
                null, null, MetricEmptyValuePolicy.ZERO, 701L, NOW);
        return draft.withValidation(new BiValidationResult(true, draft.contentDigest(), List.of(), NOW), 7L, NOW)
                .publish(701L, NOW);
    }

    static void stubDependencyClosure(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository
    ) {
        when(datasetRepository.lock(1L, 20L)).thenReturn(Optional.of(dataset()));
        when(datasetRepository.findPinnedAggregate(1L, 200L))
                .thenReturn(Optional.of(datasetVersion()));
        when(semanticRepository.lockDimension(1L, 30L)).thenReturn(Optional.of(dimension()));
        when(semanticRepository.findPinnedDimension(1L, 300L))
                .thenReturn(Optional.of(dimensionVersion()));
        when(semanticRepository.lockMetric(1L, 40L)).thenReturn(Optional.of(metric()));
        when(semanticRepository.findPinnedMetric(1L, 400L))
                .thenReturn(Optional.of(metricVersion()));
        when(chartRepository.lock(1L, 50L)).thenReturn(Optional.of(chart()));
        when(chartRepository.findPinnedAggregate(1L, 500L))
                .thenReturn(Optional.of(publishedChart()));
    }

    static BiDashboardWidget widget() {
        return new BiDashboardWidget(
                "sales", 500L, 0, 0, 6, 4, 2, 1, null, true, null);
    }

    static BiDashboardFilter filter() {
        return new BiDashboardFilter(
                "region", "Region", DimensionValueType.STRING,
                DimensionFilterOperator.EQ, false, null);
    }

    static BiDashboardFilterBinding binding() {
        return new BiDashboardFilterBinding("region", "sales", 500L, 300L, null);
    }
}
