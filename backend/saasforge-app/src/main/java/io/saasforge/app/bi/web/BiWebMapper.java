package io.saasforge.app.bi.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiValidationResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BiWebMapper {

    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private BiWebMapper() {
    }

    static DashboardPreviewView dashboardPreview(io.saasforge.bi.application.dashboard.BiDashboardApplicationService.DashboardPreview preview) {
        return new DashboardPreviewView(dashboardVersion(preview.definition()), validation(preview.validation()));
    }

    record DashboardPreviewView(DashboardVersionView definition, ValidationView validation) {
    }

    static DatasetView dataset(BiDataset dataset) {
        return new DatasetView(
                id(dataset.id()), dataset.code(), dataset.name(), dataset.description(),
                id(dataset.currentPublishedVersionId()), dataset.enabled(),
                id(dataset.createdBy()), id(dataset.updatedBy()), id(dataset.versionNo()));
    }

    static DatasetVersionView datasetVersion(BiDatasetVersion version) {
        return new DatasetVersionView(
                id(version.versionId()), id(version.datasetId()), version.revisionNo(),
                version.status().name(), id(version.exchangeQueryVersionId()),
                version.parameterSchemaSnapshot(), version.outputSchemaSnapshot(),
                version.parameterBindings().stream().map(BiWebMapper::binding).toList(),
                version.maxRows(), version.queryTimeoutSeconds(), version.cacheTtlSeconds(),
                id(version.versionNo()), validation(version.validation()), audit(version.audit()));
    }

    static DimensionView dimension(BiDimension dimension) {
        return new DimensionView(
                id(dimension.id()), id(dimension.datasetId()), dimension.code(),
                dimension.name(), dimension.description(),
                id(dimension.currentPublishedVersionId()), dimension.enabled(),
                id(dimension.versionNo()));
    }

    static MetricView metric(BiMetric metric) {
        return new MetricView(
                id(metric.id()), id(metric.datasetId()), metric.code(),
                metric.name(), metric.description(), id(metric.currentPublishedVersionId()),
                metric.enabled(), id(metric.versionNo()));
    }

    static DimensionVersionView dimensionVersion(BiDimensionVersion version) {
        return new DimensionVersionView(
                id(version.versionId()), id(version.dimensionId()), id(version.datasetId()),
                id(version.datasetVersionId()), version.revisionNo(), version.status().name(),
                version.sourceColumn(), version.valueType().name(), version.semanticType().name(),
                version.temporalSemantics().name(),
                version.timeGranularities().stream().map(Enum::name).toList(),
                version.allowedFilterOperators().stream().map(Enum::name).toList(),
                version.analysisTimeZone(), version.nullLabel(), version.displayFormat(),
                version.defaultSort(), id(version.versionNo()), validation(version.validation()), audit(version.audit()));
    }

    static MetricVersionView metricVersion(BiMetricVersion version) {
        return new MetricVersionView(
                id(version.versionId()), id(version.metricId()), id(version.datasetId()),
                id(version.datasetVersionId()), version.revisionNo(), version.status().name(),
                version.sourceColumn(), version.aggregation().name(), version.resultType().name(),
                version.displayFormat(), version.currencyOrUnit(),
                version.emptyValuePolicy().name(), id(version.versionNo()),
                validation(version.validation()), audit(version.audit()));
    }

    static ChartView chart(BiChart chart) {
        return new ChartView(
                id(chart.id()), chart.code(), chart.name(), chart.description(),
                id(chart.currentPublishedVersionId()), chart.enabled(), id(chart.versionNo()));
    }

    static ChartVersionView chartVersion(BiChartVersion version) {
        return new ChartVersionView(
                id(version.versionId()), id(version.chartId()), id(version.datasetVersionId()),
                version.revisionNo(), version.status().name(), version.chartType().name(),
                version.dimensionBindings().stream().map(BiWebMapper::dimensionBinding).toList(),
                version.metricBindings().stream().map(BiWebMapper::metricBinding).toList(),
                version.sort(), version.style(), version.topN(), id(version.versionNo()),
                validation(version.validation()), audit(version.audit()));
    }

    static DashboardView dashboard(BiDashboard dashboard) {
        return new DashboardView(
                id(dashboard.id()), dashboard.code(), dashboard.name(), dashboard.description(),
                id(dashboard.currentPublishedVersionId()), dashboard.enabled(),
                dashboard.isDefault(), dashboard.displayOrder(), id(dashboard.versionNo()));
    }

    static DashboardVersionView dashboardVersion(BiDashboardVersion version) {
        return new DashboardVersionView(
                id(version.versionId()), id(version.dashboardId()), version.revisionNo(),
                version.status().name(), version.title(), version.subtitle(),
                version.description(), version.viewPermissionCode(), version.gridColumns(),
                version.rowHeight(), version.gridGap(),
                version.rendererSpec().rendererType().name(),
                version.rendererSpec().rendererKey(),
                jsonObjectFromPayload(version.rendererSpec().rendererConfigPayload()),
                version.widgets().stream().map(BiWebMapper::widget).toList(),
                version.filters().stream().map(BiWebMapper::filter).toList(),
                version.filterBindings().stream().map(BiWebMapper::filterBinding).toList(),
                id(version.versionNo()), validation(version.validation()), audit(version.audit()));
    }

    static PublishedQueryView publishedQuery(BiPublishedQuery query) {
        return new PublishedQueryView(
                id(query.queryId()), query.queryCode(), id(query.queryVersionId()),
                query.queryVersionDigest(), id(query.dataSourceId()),
                id(query.dataSourceVersionId()), query.dataScopeResourceCode(),
                query.dataScopeEnforcement().name(), query.parameterSchemaSnapshot(),
                query.outputSchemaSnapshot(), query.maxRows(),
                query.queryTimeoutSeconds());
    }

    private static DatasetParameterBindingView binding(DatasetParameterBinding binding) {
        BiScalar value = binding.fixedValue() == null
                ? binding.defaultValue() : binding.fixedValue();
        return new DatasetParameterBindingView(
                binding.parameterName(), binding.bindingType().name(), scalarValue(value),
                binding.viewerFilterKey(), binding.required());
    }

    private static Object scalarValue(BiScalar scalar) {
        if (scalar == null) return null;
        return switch (scalar.type()) {
            case DECIMAL -> scalar.value().toString();
            case INSTANT -> ((Instant) scalar.value()).getNano() == 0
                    ? scalar.value() : scalar.value().toString();
            default -> scalar.value();
        };
    }

    private static ChartDimensionBindingView dimensionBinding(BiChartDimensionBinding binding) {
        return new ChartDimensionBindingView(
                id(binding.dimensionVersionId()), binding.role().name(), binding.orderNo(),
                binding.timeGranularity() == null ? null : binding.timeGranularity().name());
    }

    private static ChartMetricBindingView metricBinding(BiChartMetricBinding binding) {
        return new ChartMetricBindingView(
                id(binding.metricVersionId()), binding.role().name(), binding.orderNo());
    }

    private static DashboardWidgetView widget(BiDashboardWidget widget) {
        return new DashboardWidgetView(
                widget.widgetKey(), id(widget.chartVersionId()), widget.x(), widget.y(),
                widget.w(), widget.h(), widget.minW(), widget.minH(),
                widget.titleOverride(), widget.visible(), widget.refreshSeconds());
    }

    private static DashboardFilterView filter(BiDashboardFilter filter) {
        return new DashboardFilterView(
                filter.filterKey(), filter.label(), filter.valueType().name(),
                filter.operator().name(), filter.required(), scalarValue(filter.defaultValue()));
    }

    private static DashboardFilterBindingView filterBinding(
            BiDashboardFilterBinding binding
    ) {
        return new DashboardFilterBindingView(
                binding.filterKey(), binding.widgetKey(), id(binding.chartVersionId()),
                id(binding.dimensionVersionId()), binding.queryParameterName());
    }

    static ValidationView validation(BiValidationResult validation) {
        return validation == null ? null : new ValidationView(
                validation.valid(), validation.validatedDigest(), validation.issues(),
                validation.validatedAt());
    }

    static String id(Long value) {
        return value == null ? null : value.toString();
    }

    static String id(long value) {
        return Long.toString(value);
    }

    static String jsonObject(Map<String, Object> value) {
        try {
            return JSON.writeValueAsString(sanitizeJsonObject(value));
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("rendererConfig must be a JSON object", exception);
        }
    }

    static Object jsonObjectFromPayload(String payload) {
        try {
            JsonNode node = JSON.readTree(payload == null ? "{}" : payload);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("rendererConfig must be a JSON object");
            }
            return JSON.convertValue(node, Object.class);
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("rendererConfig must be a JSON object", exception);
        }
    }

    private static Map<String, Object> sanitizeJsonObject(Map<String, Object> value) {
        Map<String, Object> source = value == null ? Map.of() : value;
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new IllegalArgumentException("rendererConfig key must not be blank");
            }
            sanitized.put(entry.getKey(), sanitizeJsonValue(entry.getValue()));
        }
        return sanitized;
    }

    private static Object sanitizeJsonValue(Object value) {
        if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sanitized = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key) || key.isBlank()) {
                    throw new IllegalArgumentException("rendererConfig key must be a string");
                }
                sanitized.put(key, sanitizeJsonValue(entry.getValue()));
            }
            return sanitized;
        }
        if (value instanceof List<?> list) {
            List<Object> sanitized = new ArrayList<>(list.size());
            for (Object item : list) {
                sanitized.add(sanitizeJsonValue(item));
            }
            return sanitized;
        }
        throw new IllegalArgumentException("rendererConfig contains unsupported value");
    }

    record DatasetView(
            String datasetId, String code, String name, String description,
            String currentPublishedVersionId, boolean enabled,
            String createdBy, String updatedBy, String versionNo
    ) {
    }

    record DatasetVersionView(
            String versionId, String datasetId, int revisionNo, String status,
            String queryVersionId, String parameterSchemaSnapshot,
            String outputSchemaSnapshot, List<DatasetParameterBindingView> bindings,
            int maxRows, int queryTimeoutSeconds, int cacheTtlSeconds, String versionNo,
            ValidationView validation, VersionAuditView audit
    ) {
    }

    record DatasetParameterBindingView(
            String name, String type, Object value, String viewerFilterKey, boolean required
    ) {
    }

    record DimensionView(
            String dimensionId, String datasetId, String code, String name,
            String description, String currentPublishedVersionId, boolean enabled,
            String versionNo
    ) {
    }

    record MetricView(
            String metricId, String datasetId, String code, String name,
            String description, String currentPublishedVersionId, boolean enabled,
            String versionNo
    ) {
    }

    record DimensionVersionView(
            String versionId, String dimensionId, String datasetId, String datasetVersionId,
            int revisionNo, String status, String sourceColumn, String valueType,
            String semanticType, String temporalSemantics, List<String> timeGranularities,
            List<String> filterOperators, String analysisTimeZone, String nullLabel,
            String displayFormat, String defaultSort, String versionNo,
            ValidationView validation, VersionAuditView audit
    ) {
    }

    record MetricVersionView(
            String versionId, String metricId, String datasetId, String datasetVersionId,
            int revisionNo, String status, String sourceColumn, String aggregation,
            String resultType, String displayFormat, String currencyOrUnit,
            String emptyValuePolicy, String versionNo, ValidationView validation, VersionAuditView audit
    ) {
    }

    record ChartView(
            String chartId, String code, String name, String description,
            String currentPublishedVersionId, boolean enabled, String versionNo
    ) {
    }

    record ChartVersionView(
            String versionId, String chartId, String datasetVersionId, int revisionNo,
            String status, String chartType, List<ChartDimensionBindingView> dimensions,
            List<ChartMetricBindingView> metrics, Object sort, Object style, Integer topN,
            String versionNo, ValidationView validation, VersionAuditView audit
    ) {
    }

    record DashboardView(
            String dashboardId, String code, String name, String description,
            String currentPublishedVersionId, boolean enabled, boolean isDefault,
            int displayOrder, String versionNo
    ) {
    }

    record DashboardVersionView(
            String versionId, String dashboardId, int revisionNo, String status,
            String title, String subtitle, String description, String viewPermissionCode,
            int gridColumns, int rowHeight, int gridGap, String rendererType,
            String rendererKey, Object rendererConfig, List<DashboardWidgetView> widgets,
            List<DashboardFilterView> filters,
            List<DashboardFilterBindingView> filterBindings,
            String versionNo, ValidationView validation, VersionAuditView audit
    ) {
    }

    private static VersionAuditView audit(io.saasforge.bi.domain.version.BiVersionAudit audit) {
        return new VersionAuditView(id(audit.createdBy()), audit.updatedByType().name(), id(audit.updatedBy()),
                id(audit.publishedBy()), audit.createdAt(), audit.updatedAt(), audit.publishedAt());
    }

    record VersionAuditView(String createdBy, String updatedByType, String updatedBy, String publishedBy,
            Instant createdAt, Instant updatedAt, Instant publishedAt) {
    }

    record ValidationView(
            boolean valid, String contentDigest, List<?> issues, Instant validatedAt
    ) {
    }

    record ChartDimensionBindingView(
            String dimensionVersionId, String role, int orderNo, String timeGranularity
    ) {
    }

    record ChartMetricBindingView(
            String metricVersionId, String role, int orderNo
    ) {
    }

    record DashboardWidgetView(
            String widgetKey, String chartVersionId, int x, int y, int w, int h,
            int minW, int minH, String titleOverride, boolean visible,
            Integer refreshSeconds
    ) {
    }

    record DashboardFilterView(
            String filterKey, String label, String valueType, String operator,
            boolean required, Object defaultValue
    ) {
    }

    record DashboardFilterBindingView(
            String filterKey, String widgetKey, String chartVersionId,
            String dimensionVersionId, String queryParameterName
    ) {
    }

    record PublishedQueryView(
            String queryId, String queryCode, String queryVersionId,
            String queryVersionDigest, String dataSourceId, String dataSourceVersionId,
            String dataScopeResourceCode, String dataScopeEnforcement,
            String parameterSchemaSnapshot, String outputSchemaSnapshot,
            int maxRows, int queryTimeoutSeconds
    ) {
    }
}
