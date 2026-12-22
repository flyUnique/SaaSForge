package io.saasforge.bi.application.dashboard;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.chart.BiChartDependencies;
import io.saasforge.bi.application.chart.BiChartDimensionDependency;
import io.saasforge.bi.application.chart.BiChartValidator;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiPermissionCatalogPort;
import io.saasforge.bi.application.port.BiDashboardRendererCatalogPort;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.domain.dashboard.BiDashboardFilterBinding;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererType;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.dashboard.BiDashboardWidget;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class BiDashboardValidator {

    private static final int MAX_ISSUES = 100;
    private static final int MAX_DATASETS = 20;
    private static final Set<String> RENDERER_CONFIG_FIELDS = Set.of("slots", "options");
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private final BiPermissionCatalogPort permissionCatalog;
    private final BiDashboardRendererCatalogPort renderers;
    private final Clock clock;
    private final BiChartValidator chartValidator;
    private final BiDatasetSchemaContract schemaContract;

    public BiDashboardValidator(BiPermissionCatalogPort permissionCatalog, BiDashboardRendererCatalogPort renderers, Clock clock) {
        this(permissionCatalog, renderers, clock, new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()));
    }

    BiDashboardValidator(
            BiPermissionCatalogPort permissionCatalog,
            BiDashboardRendererCatalogPort renderers,
            Clock clock,
            BiDatasetSchemaContract schemaContract
    ) {
        this.permissionCatalog = Objects.requireNonNull(permissionCatalog, "permissionCatalog");
        this.renderers = Objects.requireNonNull(renderers, "renderers");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.chartValidator = new BiChartValidator(clock);
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
    }

    public BiValidationResult validate(
            BiDashboard stable,
            BiDashboardVersion version,
            BiDashboardDependencies dependencies,
            BiDependencyAdmission selection
    ) {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(dependencies, "dependencies");
        Issues issues = new Issues();
        if (!stable.appId().equals(version.appId())
                || !stable.id().equals(version.dashboardId())) {
            issues.add("BI_DASHBOARD_DEPENDENCY_CHANGED",
                    "Dashboard ownership has changed", "dashboard");
        }
        if (version.widgets().size() > BiDashboardVersion.MAX_WIDGETS) {
            issues.add("BI_DASHBOARD_WIDGET_LIMIT",
                    "Dashboard widget limit is exceeded", "widgets");
        }
        if (version.filters().size() > BiDashboardVersion.MAX_FILTERS) {
            issues.add("BI_DASHBOARD_FILTER_LIMIT",
                    "Dashboard filter limit is exceeded", "filters");
        }
        if (dependencies.uniqueDatasetVersionCount() > MAX_DATASETS) {
            issues.add("BI_DASHBOARD_DATASET_LIMIT",
                    "Dashboard Dataset limit is exceeded", "datasets");
        }
        if (dependencies.dependencyDrift(selection)) {
            issues.add("BI_DASHBOARD_DEPENDENCY_CHANGED",
                    "Dashboard dependency has changed", "dependencies");
        }
        validateExactDependencies(version, dependencies, selection, issues);
        if (version.viewPermissionCode() != null) {
            boolean enabled;
            try {
                enabled = permissionCatalog.isEnabled(
                        version.appId(), version.viewPermissionCode());
            } catch (RuntimeException exception) {
                enabled = false;
            }
            if (!enabled) {
                issues.add("BI_DASHBOARD_PERMISSION_INVALID",
                        "Dashboard permission is invalid", "permission");
            }
        }
        if (!version.recalculateContentDigest().equals(version.contentDigest())) {
            issues.add("BI_DASHBOARD_DIGEST_INVALID",
                    "Dashboard definition digest is invalid", "digest");
        }
        return new BiValidationResult(
                issues.values().isEmpty(), version.contentDigest(),
                issues.values(), clock.instant());
    }

    private void validateExactDependencies(
            BiDashboardVersion version,
            BiDashboardDependencies dependencies,
            BiDependencyAdmission selection,
            Issues issues
    ) {
        Map<String, BiDashboardWidget> widgetsByKey = new LinkedHashMap<>();
        for (BiDashboardWidget widget : version.widgets()) {
            widgetsByKey.put(widget.widgetKey(), widget);
            BiDashboardDependencies.BiDashboardChartDependency dependency =
                    dependencies.chart(widget.chartVersionId()).orElse(null);
            if (dependency == null) {
                issues.add("BI_DASHBOARD_DEPENDENCY_CHANGED",
                        "Dashboard dependency has changed", "dependencies");
            } else if (!chartValidator.validate(
                    dependency.chart(), dependency.chartVersion(),
                    dependency.chartDependencies(), selection).valid()) {
                issues.add("BI_DASHBOARD_DEPENDENCY_CHANGED",
                        "Dashboard dependency has changed", "dependencies");
            }
        }
        validateRenderer(version.rendererSpec(), widgetsByKey, issues);
        Map<String, BiDashboardFilter> filtersByKey = new LinkedHashMap<>();
        for (BiDashboardFilter filter : version.filters()) {
            filtersByKey.put(filter.filterKey(), filter);
        }
        for (BiDashboardFilterBinding binding : version.filterBindings()) {
            BiDashboardWidget widget = widgetsByKey.get(binding.widgetKey());
            BiDashboardFilter filter = filtersByKey.get(binding.filterKey());
            Optional<BiDashboardDependencies.BiDashboardChartDependency> dependency =
                    dependencies.chart(binding.chartVersionId());
            if (widget == null || filter == null
                    || !binding.chartVersionId().equals(widget.chartVersionId())
                    || dependency.isEmpty()
                    || !validBindingTarget(filter, binding, dependency.get())) {
                issues.add("BI_DASHBOARD_BINDING_INVALID",
                        "Dashboard filter binding is invalid", "bindings");
            }
        }
    }

    private boolean validBindingTarget(
            BiDashboardFilter filter,
            BiDashboardFilterBinding binding,
            BiDashboardDependencies.BiDashboardChartDependency dependency
    ) {
        BiChartDependencies chartDependencies = dependency.chartDependencies();
        if (binding.dimensionVersionId() != null) {
            BiChartDimensionDependency dimension = chartDependencies
                    .dimension(binding.dimensionVersionId()).orElse(null);
            return dimension != null
                    && dependency.chartVersion().dimensionBindings().stream().anyMatch(
                    item -> item.dimensionVersionId().equals(binding.dimensionVersionId()))
                    && dimension.version().datasetVersionId().equals(
                    chartDependencies.datasetVersion().versionId())
                    && dimension.version().valueType() == filter.valueType()
                    && dimension.version().allowedFilterOperators().contains(filter.operator());
        }
        if (!singleScalarOperator(filter.operator())) {
            return false;
        }
        DatasetParameterBinding parameter = chartDependencies.datasetVersion()
                .parameterBindings().stream()
                .filter(candidate -> candidate.parameterName().equals(
                        binding.queryParameterName()))
                .findFirst().orElse(null);
        if (parameter == null
                || parameter.bindingType() != DatasetParameterBindingType.VIEWER_FILTER
                || !filter.filterKey().equals(parameter.viewerFilterKey())) {
            return false;
        }
        try {
            BiDatasetSchemaContract.ParameterDefinition definition = schemaContract.validate(
                    chartDependencies.datasetVersion().parameterSchemaSnapshot(),
                    chartDependencies.datasetVersion().outputSchemaSnapshot())
                    .parameters().get(parameter.parameterName());
            return definition != null && definition.type() == scalarType(filter.valueType());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static boolean singleScalarOperator(DimensionFilterOperator operator) {
        return operator == DimensionFilterOperator.EQ
                || operator == DimensionFilterOperator.GTE
                || operator == DimensionFilterOperator.LTE;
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

    private void validateRenderer(
            BiDashboardRendererSpec spec,
            Map<String, BiDashboardWidget> widgetsByKey,
            Issues issues
    ) {
        if (spec.rendererType() == BiDashboardRendererType.GRID) {
            return;
        }
        var definition = renderers.find(spec.rendererKey()).orElse(null);
        if (definition == null) {
            issues.add("BI_DASHBOARD_RENDERER_UNAVAILABLE", "Dashboard renderer program is unavailable", "renderer.key");
            return;
        }
        JsonNode config;
        try {
            config = JSON.readTree(spec.rendererConfigPayload());
        } catch (Exception exception) {
            issues.add("BI_DASHBOARD_RENDERER_INVALID",
                    "Dashboard renderer config is invalid", "renderer.config");
            return;
        }
        if (config == null || !config.isObject()) {
            issues.add("BI_DASHBOARD_RENDERER_INVALID",
                    "Dashboard renderer config is invalid", "renderer.config");
            return;
        }
        config.propertyNames().iterator().forEachRemaining(field -> {
            if (!RENDERER_CONFIG_FIELDS.contains(field)) {
                issues.add("BI_DASHBOARD_RENDERER_INVALID",
                        "Dashboard renderer config field is unsupported", "renderer." + field);
            }
        });
        JsonNode slots = config.get("slots");
        if (slots == null || !slots.isObject()) {
            issues.add("BI_DASHBOARD_RENDERER_INVALID",
                    "Dashboard renderer slots must be an object", "renderer.slots");
        } else {
            slots.properties().iterator().forEachRemaining(slot -> {
                JsonNode widget = slot.getValue();
                if (slot.getKey().isBlank() || !widget.isTextual() || widget.asText().isBlank()
                        || !widgetsByKey.containsKey(widget.asText())) {
                    issues.add("BI_DASHBOARD_RENDERER_INVALID",
                            "Dashboard renderer widget is invalid", "renderer.slots." + slot.getKey());
                }
            });
        }
        validateRendererFields(slots, definition.dataSlots(), "slots", issues);
        JsonNode options = config.get("options");
        validateRendererFields(options, definition.optionFields(), "options", issues);
        if (options != null && !options.isObject()) {
            issues.add("BI_DASHBOARD_RENDERER_INVALID",
                    "Dashboard renderer options must be an object", "renderer.options");
        }
    }

    private static void validateRendererFields(JsonNode configured, Map<String, Boolean> declared, String path, Issues issues) {
        if (configured != null && configured.isObject()) {
            configured.propertyNames().iterator().forEachRemaining(field -> {
                if (!declared.containsKey(field)) issues.add("BI_DASHBOARD_RENDERER_CONTRACT_MISMATCH",
                        "Dashboard renderer field is not declared", "renderer." + path + "." + field);
            });
        }
        declared.forEach((field, required) -> {
            if (required && (configured == null || !configured.hasNonNull(field)))
                issues.add("BI_DASHBOARD_RENDERER_CONTRACT_MISMATCH", "Dashboard renderer field is required",
                        "renderer." + path + "." + field);
        });
    }

    private static final class Issues {
        private final List<BiValidationIssue> values = new ArrayList<>();

        void add(String code, String message, String path) {
            if (values.size() < MAX_ISSUES) {
                values.add(new BiValidationIssue(code, message, path));
            }
        }

        List<BiValidationIssue> values() {
            return List.copyOf(values);
        }
    }
}
