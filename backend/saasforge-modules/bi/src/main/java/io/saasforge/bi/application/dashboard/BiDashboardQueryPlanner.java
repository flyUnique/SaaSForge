package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartDimensionDependency;
import io.saasforge.bi.application.chart.BiChartMetricDependency;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BiDashboardQueryPlanner {

    private static final int MAX_UNIQUE_DATASETS = 20;

    private final BiChartRepository chartRepository;
    private final BiDatasetRepository datasetRepository;
    private final BiSemanticRepository semanticRepository;
    private final BiDatasetSchemaContract schemaContract;

    public BiDashboardQueryPlanner(
            BiChartRepository chartRepository,
            BiDatasetRepository datasetRepository,
            BiSemanticRepository semanticRepository
    ) {
        this.chartRepository = Objects.requireNonNull(chartRepository, "chartRepository");
        this.datasetRepository = Objects.requireNonNull(datasetRepository, "datasetRepository");
        this.semanticRepository = Objects.requireNonNull(semanticRepository, "semanticRepository");
        this.schemaContract = new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper());
    }

    public BiDashboardQueryPlan plan(
            Long appId,
            BiDashboardVersion dashboard,
            BiDashboardQueryCommand command
    ) {
        Objects.requireNonNull(appId, "appId");
        Objects.requireNonNull(dashboard, "dashboard");
        Objects.requireNonNull(command, "command");
        if (command.expectedRevision() != null
                && command.expectedRevision() != dashboard.revisionNo()) {
            throw error("BI_DASHBOARD_REVISION_STALE");
        }
        LinkedHashMap<String, BiDashboardWidget> widgetsByKey = widgets(dashboard, command);
        LinkedHashMap<String, BiDashboardFilter> filtersByKey = filters(dashboard, command);
        LinkedHashMap<String, PlanBuilder> builders = new LinkedHashMap<>();
        LinkedHashMap<String, String> waiting = new LinkedHashMap<>();
        LinkedHashMap<String, String> widgetErrors = new LinkedHashMap<>();
        NativeVersions selectedVersions = selectVersions(appId, widgetsByKey.values().stream()
                .filter(widget -> !missingRequiredDimensionFilter(dashboard, filtersByKey, command.filters(), widget.widgetKey())).toList());
        for (BiDashboardWidget widget : widgetsByKey.values()) {
            if (missingRequiredDimensionFilter(
                    dashboard, filtersByKey, command.filters(), widget.widgetKey())) {
                waiting.put(widget.widgetKey(), "BI_REQUIRED_INPUT_MISSING");
                continue;
            }
            try {
                BiChartVersion chart = chartVersion(appId, widget, selectedVersions);
                BiChartDependencies closure = dependencies(appId, chart, selectedVersions);
                BiDatasetVersion dataset = closure.datasetVersion();
                Map<String, BiScalar> parameters = parameters(
                        dataset, dashboard, filtersByKey, command.filters(), widget.widgetKey());
                if (parameters == null) {
                    waiting.put(widget.widgetKey(), "BI_REQUIRED_INPUT_MISSING");
                    continue;
                }
                String key = normalizedPlanKey(dataset, parameters);
                builders.computeIfAbsent(key, ignored -> new PlanBuilder(key, dataset, parameters))
                        .add(widget.widgetKey(), chart, closure);
            } catch (BiRuntimeException exception) {
                if ("BI_FILTER_INVALID".equals(exception.code())) {
                    throw exception;
                }
                widgetErrors.put(widget.widgetKey(), widgetCode(exception.code()));
            } catch (RuntimeException exception) {
                widgetErrors.put(widget.widgetKey(), "BI_SCHEMA_CHANGED");
            }
        }
        if (builders.size() > MAX_UNIQUE_DATASETS) {
            throw error("BI_DASHBOARD_DATASET_LIMIT");
        }
        List<BiDatasetPlan> plans = builders.values().stream().map(PlanBuilder::build).toList();
        return new BiDashboardQueryPlan(
                dashboard, widgetsByKey, filtersByKey, plans, waiting, widgetErrors);
    }

    /** Metadata admission for every declared widget, independent of viewer filter completeness. */
    void requireDependencies(Long appId, List<BiDashboardWidget> widgets) {
        Objects.requireNonNull(appId, "appId");
        Objects.requireNonNull(widgets, "widgets");
        NativeVersions selected = selectVersions(appId, widgets);
        for (BiDashboardWidget widget : widgets) {
            dependencies(appId, chartVersion(appId, widget, selected), selected);
        }
    }

    private static LinkedHashMap<String, BiDashboardWidget> widgets(
            BiDashboardVersion dashboard,
            BiDashboardQueryCommand command
    ) {
        LinkedHashMap<String, BiDashboardWidget> all = new LinkedHashMap<>();
        dashboard.widgets().forEach(widget -> all.put(widget.widgetKey(), widget));
        LinkedHashMap<String, BiDashboardWidget> selected = new LinkedHashMap<>();
        Set<String> requested = command.widgetKeys();
        if (requested.isEmpty()) {
            all.forEach((key, widget) -> {
                if (widget.visible()) {
                    selected.put(key, widget);
                }
            });
        } else {
            for (String key : requested) {
                if (!all.containsKey(key)) {
                    throw error("BI_WIDGET_KEY_INVALID");
                }
            }
            all.forEach((key, widget) -> {
                if (requested.contains(key)) {
                    selected.put(key, widget);
                }
            });
        }
        return selected;
    }

    private static LinkedHashMap<String, BiDashboardFilter> filters(
            BiDashboardVersion dashboard,
            BiDashboardQueryCommand command
    ) {
        LinkedHashMap<String, BiDashboardFilter> values = new LinkedHashMap<>();
        dashboard.filters().forEach(filter -> values.put(filter.filterKey(), filter));
        for (String key : command.filters().keySet()) {
            BiDashboardFilter filter = values.get(key);
            if (filter == null) {
                throw error("BI_FILTER_INVALID");
            }
            validateFilterValue(filter, command.filters().get(key));
        }
        return values;
    }

    private record NativeVersions(Map<Long, BiChartVersion> charts, Map<Long, BiDatasetVersion> datasets,
            Map<Long, BiDimensionVersion> dimensions, Map<Long, BiMetricVersion> metrics) { }

    private NativeVersions selectVersions(Long appId, java.util.Collection<BiDashboardWidget> widgets) {
        try {
            var charts = chartRepository.findPinnedAggregates(appId, widgets.stream()
                    .map(BiDashboardWidget::chartVersionId).toList());
            var datasets = datasetRepository.findPinnedAggregates(appId, charts.stream()
                    .map(BiChartVersion::datasetVersionId).toList());
            var dimensions = semanticRepository.findPinnedDimensions(appId, charts.stream()
                    .flatMap(chart -> chart.dimensionBindings().stream()).map(binding -> binding.dimensionVersionId()).toList());
            var metrics = semanticRepository.findPinnedMetrics(appId, charts.stream()
                    .flatMap(chart -> chart.metricBindings().stream()).map(binding -> binding.metricVersionId()).toList());
            return new NativeVersions(
                    charts.stream().collect(java.util.stream.Collectors.toMap(BiChartVersion::versionId, item -> item)),
                    datasets.stream().collect(java.util.stream.Collectors.toMap(BiDatasetVersion::versionId, item -> item)),
                    dimensions.stream().collect(java.util.stream.Collectors.toMap(BiDimensionVersion::versionId, item -> item)),
                    metrics.stream().collect(java.util.stream.Collectors.toMap(BiMetricVersion::versionId, item -> item)));
        } catch (RuntimeException sourceFailure) {
            // Preserve the existing per-widget error boundary if a batch source is unavailable.
            return null;
        }
    }

    private BiChartVersion chartVersion(
            Long appId,
            BiDashboardWidget widget,
            NativeVersions selected
    ) {
        return (selected == null ? chartRepository.findPinnedAggregate(appId, widget.chartVersionId())
                : java.util.Optional.ofNullable(selected.charts().get(widget.chartVersionId())))
                .filter(version -> executable(version.status()))
                .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
    }

    private BiChartDependencies dependencies(
            Long appId,
            BiChartVersion chartVersion,
            NativeVersions selected
    ) {
        BiDatasetVersion datasetVersion = (selected == null ? datasetRepository.findPinnedAggregate(
                appId, chartVersion.datasetVersionId()) : java.util.Optional.ofNullable(selected.datasets().get(chartVersion.datasetVersionId())))
                .filter(version -> executable(version.status()))
                .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
        BiDataset dataset = datasetRepository.find(appId, datasetVersion.datasetId())
                .filter(BiDataset::enabled)
                .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
        List<BiChartDimensionDependency> dimensions = dimensions(appId, chartVersion, selected);
        List<BiChartMetricDependency> metrics = metrics(appId, chartVersion, selected);
        BiChart chart = chartRepository.find(appId, chartVersion.chartId())
                .filter(BiChart::enabled)
                .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
        return new BiChartDependencies(dataset, datasetVersion, dimensions, metrics);
    }

    private List<BiChartDimensionDependency> dimensions(Long appId, BiChartVersion chart, NativeVersions selected) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        chart.dimensionBindings().forEach(binding -> ids.add(binding.dimensionVersionId()));
        List<BiChartDimensionDependency> values = new ArrayList<>();
        for (Long versionId : ids) {
            BiDimensionVersion version = (selected == null ? semanticRepository.findPinnedDimension(appId, versionId)
                    : java.util.Optional.ofNullable(selected.dimensions().get(versionId)))
                    .filter(item -> executable(item.status()))
                    .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
            BiDimension stable = semanticRepository.findDimension(appId, version.dimensionId())
                    .filter(BiDimension::enabled)
                    .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
            values.add(new BiChartDimensionDependency(stable, version));
        }
        values.sort(Comparator.comparing(value -> value.stable().id()));
        return values;
    }

    private List<BiChartMetricDependency> metrics(Long appId, BiChartVersion chart, NativeVersions selected) {
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        chart.metricBindings().forEach(binding -> ids.add(binding.metricVersionId()));
        List<BiChartMetricDependency> values = new ArrayList<>();
        for (Long versionId : ids) {
            BiMetricVersion version = (selected == null ? semanticRepository.findPinnedMetric(appId, versionId)
                    : java.util.Optional.ofNullable(selected.metrics().get(versionId)))
                    .filter(item -> executable(item.status()))
                    .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
            BiMetric stable = semanticRepository.findMetric(appId, version.metricId())
                    .filter(BiMetric::enabled)
                    .orElseThrow(() -> error("BI_DEPENDENCY_UNAVAILABLE"));
            values.add(new BiChartMetricDependency(stable, version));
        }
        values.sort(Comparator.comparing(value -> value.stable().id()));
        return values;
    }

    private Map<String, BiScalar> parameters(
            BiDatasetVersion dataset,
            BiDashboardVersion dashboard,
            Map<String, BiDashboardFilter> filtersByKey,
            Map<String, BiFilterValue> suppliedFilters,
            String widgetKey
    ) {
        BiDatasetSchemaContract.ValidatedSchemas schemas = schemaContract.validate(
                dataset.parameterSchemaSnapshot(), dataset.outputSchemaSnapshot());
        LinkedHashMap<String, BiScalar> values = new LinkedHashMap<>();
        for (DatasetParameterBinding binding : dataset.parameterBindings()) {
            BiDatasetSchemaContract.ParameterDefinition definition =
                    schemas.parameters().get(binding.parameterName());
            if (definition == null) {
                throw error("BI_SCHEMA_CHANGED");
            }
            if (binding.bindingType() == DatasetParameterBindingType.FIXED) {
                if (!schemaContract.compatible(binding.fixedValue(), definition)) {
                    throw error("BI_SCHEMA_CHANGED");
                }
                values.put(binding.parameterName(), binding.fixedValue());
                continue;
            }
            BiDashboardFilterBinding dashboardBinding = parameterBinding(
                    dashboard, widgetKey, binding.parameterName());
            if (dashboardBinding == null) {
                if (binding.defaultValue() != null
                        && schemaContract.compatible(binding.defaultValue(), definition)) {
                    values.put(binding.parameterName(), binding.defaultValue());
                    continue;
                }
                if (binding.required() || definition.required()) {
                    throw error("BI_SCHEMA_CHANGED");
                }
                continue;
            }
            BiDashboardFilter filter = filtersByKey.get(dashboardBinding.filterKey());
            if (filter == null || !filter.filterKey().equals(binding.viewerFilterKey())) {
                throw error("BI_SCHEMA_CHANGED");
            }
            BiFilterValue supplied = suppliedFilters.get(filter.filterKey());
            BiScalar scalar = supplied == null
                    ? firstNonNull(binding.defaultValue(), filter.defaultValue())
                    : scalarFilterValue(supplied);
            if (scalar == null) {
                if (binding.required() || definition.required() || filter.required()) {
                    return null;
                }
                continue;
            }
            if (!schemaContract.compatible(scalar, definition)) {
                throw error("BI_SCHEMA_CHANGED");
            }
            values.put(binding.parameterName(), scalar);
        }
        return Map.copyOf(values);
    }

    private static boolean missingRequiredDimensionFilter(
            BiDashboardVersion dashboard,
            Map<String, BiDashboardFilter> filtersByKey,
            Map<String, BiFilterValue> suppliedFilters,
            String widgetKey
    ) {
        for (BiDashboardFilterBinding binding : dashboard.filterBindings()) {
            if (!binding.widgetKey().equals(widgetKey) || binding.dimensionVersionId() == null) {
                continue;
            }
            BiDashboardFilter filter = filtersByKey.get(binding.filterKey());
            if (filter != null && filter.required()
                    && filter.defaultValue() == null
                    && !suppliedFilters.containsKey(filter.filterKey())) {
                return true;
            }
        }
        return false;
    }

    private static BiDashboardFilterBinding parameterBinding(
            BiDashboardVersion dashboard,
            String widgetKey,
            String parameterName
    ) {
        for (BiDashboardFilterBinding binding : dashboard.filterBindings()) {
            if (binding.widgetKey().equals(widgetKey)
                    && parameterName.equals(binding.queryParameterName())) {
                return binding;
            }
        }
        return null;
    }

    static String normalizedPlanKey(
            BiDatasetVersion dataset,
            Map<String, BiScalar> parameters
    ) {
        StringBuilder key = new StringBuilder();
        appendToken(key, String.valueOf(dataset.versionId()));
        appendToken(key, String.valueOf(parameters.size()));
        parameters.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    appendToken(key, entry.getKey());
                    appendToken(key, entry.getValue().type().name());
                    appendToken(key, String.valueOf(entry.getValue().value()));
                });
        return key.toString();
    }

    private static void appendToken(StringBuilder target, String value) {
        target.append(value.length()).append(':').append(value);
    }

    private static void validateFilterValue(BiDashboardFilter filter, BiFilterValue value) {
        List<BiScalar> values = value.values();
        switch (filter.operator()) {
            case EQ, GTE, LTE -> {
                if (values.size() != 1) {
                    throw error("BI_FILTER_INVALID");
                }
            }
            case BETWEEN -> {
                if (values.size() != 2) {
                    throw error("BI_FILTER_INVALID");
                }
            }
            case IN -> {
                if (values.isEmpty() || values.size() > 100) {
                    throw error("BI_FILTER_INVALID");
                }
            }
            case IS_NULL -> {
                if (!values.isEmpty()) {
                    throw error("BI_FILTER_INVALID");
                }
            }
        }
        BiScalarType expected = scalarType(filter.valueType());
        values.forEach(scalar -> {
            if (scalar.type() != expected) {
                throw error("BI_FILTER_INVALID");
            }
        });
    }

    private static BiScalar scalarFilterValue(BiFilterValue value) {
        if (value.values().size() != 1) {
            throw error("BI_FILTER_INVALID");
        }
        return value.values().getFirst();
    }

    private static BiScalar firstNonNull(BiScalar first, BiScalar second) {
        return first != null ? first : second;
    }

    private static BiScalarType scalarType(DimensionValueType type) {
        return switch (type) {
            case STRING -> BiScalarType.STRING;
            case BOOLEAN -> BiScalarType.BOOLEAN;
            case DATE -> BiScalarType.DATE;
            case DATETIME -> BiScalarType.INSTANT;
            case INTEGER -> BiScalarType.INTEGER;
            case DECIMAL -> BiScalarType.DECIMAL;
        };
    }

    private static String widgetCode(String code) {
        return switch (code) {
            case "BI_DATA_SCOPE_DENIED", "BI_DEPENDENCY_UNAVAILABLE", "BI_SCHEMA_CHANGED",
                 "BI_QUERY_SCHEMA_CHANGED", "BI_QUERY_TIMEOUT", "BI_QUERY_UNAVAILABLE",
                 "BI_RESULT_TOO_LARGE" -> code;
            default -> "BI_WIDGET_QUERY_FAILED";
        };
    }

    private static boolean executable(BiVersionStatus status) {
        return status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED;
    }

    private static BiRuntimeException error(String code) {
        return new BiRuntimeException(code, code);
    }

    private static final class PlanBuilder {
        private final String key;
        private final BiDatasetVersion dataset;
        private final Map<String, BiScalar> parameters;
        private final List<String> widgetKeys = new ArrayList<>();
        private final Map<String, BiChartVersion> chartVersions = new LinkedHashMap<>();
        private final Map<String, BiChartDependencies> chartDependencies = new LinkedHashMap<>();

        private PlanBuilder(
                String key,
                BiDatasetVersion dataset,
                Map<String, BiScalar> parameters
        ) {
            this.key = key;
            this.dataset = dataset;
            this.parameters = parameters;
        }

        private PlanBuilder add(
                String widgetKey,
                BiChartVersion chartVersion,
                BiChartDependencies dependencies
        ) {
            widgetKeys.add(widgetKey);
            chartVersions.put(widgetKey, chartVersion);
            chartDependencies.put(widgetKey, dependencies);
            return this;
        }

        private BiDatasetPlan build() {
            return new BiDatasetPlan(
                    key, dataset, parameters, widgetKeys, chartVersions, chartDependencies);
        }
    }
}
