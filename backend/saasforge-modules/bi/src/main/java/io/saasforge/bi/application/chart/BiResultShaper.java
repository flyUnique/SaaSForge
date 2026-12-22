package io.saasforge.bi.application.chart;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.application.semantic.BiTemporalBucketer;
import io.saasforge.bi.domain.chart.BiChartDimensionBinding;
import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricBinding;
import io.saasforge.bi.domain.chart.BiChartSortTarget;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.chart.BiNullOrder;
import io.saasforge.bi.domain.chart.BiSortDirection;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class BiResultShaper {

    private static final int MAX_TABLE_ROWS = 100;
    private static final int MAX_POINTS = 1_000;
    private static final int MAX_AXIS_LABEL_LENGTH = 4_096;
    private static final MathContext AVERAGE_CONTEXT = MathContext.DECIMAL128;

    private final BiDatasetSchemaContract schemaContract;

    public BiResultShaper() {
        this(new BiDatasetSchemaContract(new tools.jackson.databind.json.JsonMapper()));
    }

    public BiResultShaper(BiDatasetSchemaContract schemaContract) {
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
    }

    public BiChartData shape(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            BiDatasetQueryResult result,
            List<BiDimensionFilter> filters
    ) {
        requireValidated(chart);
        Objects.requireNonNull(dependencies, "dependencies");
        Objects.requireNonNull(result, "result");
        List<BiDimensionFilter> normalizedFilters = validateFilters(
                chart, dependencies, filters);
        validateRows(chart, dependencies, result);
        List<BiDatasetRow> filtered = result.rows().stream()
                .filter(row -> matchesAll(row, normalizedFilters, dependencies))
                .toList();
        return switch (chart.chartType()) {
            case KPI -> shapeKpi(chart, dependencies, filtered);
            case TABLE -> shapeTable(chart, dependencies, filtered);
            case LINE, AREA, BAR, STACKED_BAR, PIE, DONUT ->
                    shapeGrouped(chart, dependencies, filtered);
        };
    }

    private static void requireValidated(BiChartVersion chart) {
        Objects.requireNonNull(chart, "chart");
        if (chart.validation() == null
                || !chart.validation().valid()
                || !chart.contentDigest().equals(chart.validation().validatedDigest())
                || !chart.contentDigest().equals(chart.recalculateContentDigest())) {
            throw resultError("BI_CHART_DIGEST_INVALID", "Chart definition is not validated");
        }
    }

    private static List<BiDimensionFilter> validateFilters(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiDimensionFilter> filters
    ) {
        List<BiDimensionFilter> values = List.copyOf(Objects.requireNonNull(filters, "filters"));
        Map<Long, Integer> bindingOrder = new LinkedHashMap<>();
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            bindingOrder.put(binding.dimensionVersionId(), binding.orderNo());
        }
        Set<Long> seen = new HashSet<>();
        for (BiDimensionFilter filter : values) {
            if (filter == null || !seen.add(filter.dimensionVersionId())
                    || !bindingOrder.containsKey(filter.dimensionVersionId())) {
                throw filterError();
            }
            BiDimensionVersion dimension = dependencies.dimension(filter.dimensionVersionId())
                    .map(BiChartDimensionDependency::version).orElseThrow(
                            BiResultShaper::filterError);
            if (!dimension.allowedFilterOperators().contains(filter.operator())) {
                throw filterError();
            }
            int expected = switch (filter.operator()) {
                case EQ, GTE, LTE -> 1;
                case BETWEEN -> 2;
                case IS_NULL -> 0;
                case IN -> -1;
            };
            if ((expected >= 0 && filter.values().size() != expected)
                    || (filter.operator() == DimensionFilterOperator.IN
                    && (filter.values().isEmpty() || filter.values().size() > 100))) {
                throw filterError();
            }
            for (BiScalar scalar : filter.values()) {
                if (scalar.type() == BiScalarType.NULL
                        || scalar.type() != scalarType(dimension.valueType())) {
                    throw filterError();
                }
            }
            if (filter.operator() == DimensionFilterOperator.BETWEEN
                    && compare(filter.values().get(0), filter.values().get(1)) > 0) {
                throw filterError();
            }
        }
        return values.stream().sorted(Comparator.comparingInt(
                value -> bindingOrder.get(value.dimensionVersionId()))).toList();
    }

    private void validateRows(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            BiDatasetQueryResult result
    ) {
        Set<String> columns = Set.copyOf(result.columns());
        Map<String, BiScalarType> sourceTypes = sourceTypes(dependencies);
        Set<Long> requiredDimensions = new LinkedHashSet<>();
        chart.dimensionBindings().forEach(value ->
                requiredDimensions.add(value.dimensionVersionId()));
        Set<Long> requiredMetrics = new LinkedHashSet<>();
        chart.metricBindings().forEach(value -> requiredMetrics.add(value.metricVersionId()));
        for (Long id : requiredDimensions) {
            BiDimensionVersion dimension = dependencies.dimension(id)
                    .map(BiChartDimensionDependency::version)
                    .orElseThrow(BiResultShaper::rowError);
            if (!columns.contains(dimension.sourceColumn())) {
                throw rowError();
            }
            BiScalarType expected = scalarType(dimension.valueType());
            if (sourceTypes.get(dimension.sourceColumn()) != expected) {
                throw rowError();
            }
            validateSource(result.rows(), dimension.sourceColumn(), expected);
        }
        for (Long id : requiredMetrics) {
            BiMetricVersion metric = dependencies.metric(id)
                    .map(BiChartMetricDependency::version)
                    .orElseThrow(BiResultShaper::rowError);
            if (metric.aggregation() == MetricAggregation.COUNT_ROWS) {
                continue;
            }
            if (!columns.contains(metric.sourceColumn())) {
                throw rowError();
            }
            BiScalarType expected = sourceTypes.get(metric.sourceColumn());
            if (expected == null) {
                throw rowError();
            }
            validateSource(result.rows(), metric.sourceColumn(), expected);
        }
    }

    private Map<String, BiScalarType> sourceTypes(BiChartDependencies dependencies) {
        try {
            BiDatasetSchemaContract.ValidatedSchemas schemas = schemaContract.validate(
                    dependencies.datasetVersion().parameterSchemaSnapshot(),
                    dependencies.datasetVersion().outputSchemaSnapshot());
            LinkedHashMap<String, BiScalarType> types = new LinkedHashMap<>();
            for (BiDatasetSchemaContract.OutputColumn column : schemas.columns()) {
                types.put(column.name(), outputScalarType(column.type()));
            }
            return Map.copyOf(types);
        } catch (RuntimeException exception) {
            throw rowError();
        }
    }

    private static void validateSource(
            List<BiDatasetRow> rows,
            String sourceColumn,
            BiScalarType expected
    ) {
        for (BiDatasetRow row : rows) {
            BiScalar scalar = row.values().get(sourceColumn);
            if (scalar == null || scalar.type() != BiScalarType.NULL
                    && scalar.type() != expected) {
                throw rowError();
            }
        }
    }

    private static boolean matchesAll(
            BiDatasetRow row,
            List<BiDimensionFilter> filters,
            BiChartDependencies dependencies
    ) {
        for (BiDimensionFilter filter : filters) {
            BiDimensionVersion dimension = dependencies.dimension(filter.dimensionVersionId())
                    .orElseThrow().version();
            BiScalar actual = row.values().get(dimension.sourceColumn());
            if (!matches(actual, filter)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(BiScalar actual, BiDimensionFilter filter) {
        if (filter.operator() == DimensionFilterOperator.IS_NULL) {
            return actual.type() == BiScalarType.NULL;
        }
        if (actual.type() == BiScalarType.NULL) {
            return false;
        }
        return switch (filter.operator()) {
            case EQ -> compare(actual, filter.values().getFirst()) == 0;
            case IN -> filter.values().stream().anyMatch(value -> compare(actual, value) == 0);
            case BETWEEN -> compare(actual, filter.values().get(0)) >= 0
                    && compare(actual, filter.values().get(1)) <= 0;
            case GTE -> compare(actual, filter.values().getFirst()) >= 0;
            case LTE -> compare(actual, filter.values().getFirst()) <= 0;
            case IS_NULL -> false;
        };
    }

    private static BiChartData shapeKpi(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiDatasetRow> rows
    ) {
        LinkedHashMap<String, BigDecimal> metrics = new LinkedHashMap<>();
        for (BiChartMetricBinding binding : chart.metricBindings()) {
            BiChartMetricDependency dependency = dependencies.metric(binding.metricVersionId())
                    .orElseThrow(BiResultShaper::rowError);
            metrics.put(dependency.stable().code(), aggregate(dependency.version(), rows));
        }
        return new BiChartData(List.of(), List.of(), List.of(), List.of(), metrics);
    }

    private static BiChartData shapeTable(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiDatasetRow> rows
    ) {
        List<Group> groups = group(chart, dependencies, rows, true);
        groups = sortAndLimit(chart, dependencies, groups);
        if (groups.size() > MAX_TABLE_ROWS) {
            throw pointError();
        }
        List<BiChartColumn> columns = new ArrayList<>();
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            BiChartDimensionDependency dependency = dependencies.dimension(
                    binding.dimensionVersionId()).orElseThrow(BiResultShaper::rowError);
            columns.add(new BiChartColumn(
                    dependency.stable().code(), dependency.stable().name(),
                    scalarType(dependency.version().valueType()), binding.role().name()));
        }
        for (BiChartMetricBinding binding : chart.metricBindings()) {
            BiChartMetricDependency dependency = dependencies.metric(binding.metricVersionId())
                    .orElseThrow(BiResultShaper::rowError);
            columns.add(new BiChartColumn(
                    dependency.stable().code(), dependency.stable().name(),
                    scalarType(dependency.version().resultType()), binding.role().name()));
        }
        List<Map<String, BiScalar>> output = new ArrayList<>();
        for (Group group : groups) {
            LinkedHashMap<String, BiScalar> row = new LinkedHashMap<>();
            for (int index = 0; index < chart.dimensionBindings().size(); index++) {
                BiChartDimensionDependency dependency = dependencies.dimension(
                                chart.dimensionBindings().get(index).dimensionVersionId())
                        .orElseThrow(BiResultShaper::rowError);
                row.put(dependency.stable().code(), group.dimensions().get(index));
            }
            for (int index = 0; index < chart.metricBindings().size(); index++) {
                BiChartMetricDependency dependency = dependencies.metric(
                                chart.metricBindings().get(index).metricVersionId())
                        .orElseThrow(BiResultShaper::rowError);
                row.put(dependency.stable().code(), metricScalar(
                        dependency.version(), group.metrics().get(index)));
            }
            output.add(row);
        }
        return new BiChartData(columns, List.of(), List.of(), output, Map.of());
    }

    private static BiChartData shapeGrouped(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiDatasetRow> rows
    ) {
        List<Group> groups = sortAndLimit(
                chart, dependencies, group(chart, dependencies, rows, false));
        LinkedHashMap<BiScalar, AxisValue> categories = new LinkedHashMap<>();
        LinkedHashMap<BiScalar, AxisValue> seriesValues = new LinkedHashMap<>();
        for (Group group : groups) {
            categories.putIfAbsent(group.category().scalar(), group.category());
            seriesValues.putIfAbsent(group.series().scalar(), group.series());
        }
        List<AxisValue> categoryAxes = List.copyOf(categories.values());
        List<AxisValue> seriesAxes = List.copyOf(seriesValues.values());
        int emittedSeriesCount;
        try {
            emittedSeriesCount = Math.multiplyExact(
                    chart.metricBindings().size(), seriesAxes.size());
        } catch (ArithmeticException exception) {
            throw pointError();
        }
        if (!categoryAxes.isEmpty()
                && emittedSeriesCount > MAX_POINTS / categoryAxes.size()) {
            throw pointError();
        }
        List<String> categoryList = categoryAxes.stream().map(AxisValue::label).toList();
        List<BiChartSeries> series = new ArrayList<>();
        for (int metricIndex = 0; metricIndex < chart.metricBindings().size(); metricIndex++) {
            BiChartMetricDependency metric = dependencies.metric(
                            chart.metricBindings().get(metricIndex).metricVersionId())
                    .orElseThrow(BiResultShaper::rowError);
            for (int seriesIndex = 0; seriesIndex < seriesAxes.size(); seriesIndex++) {
                AxisValue seriesAxis = seriesAxes.get(seriesIndex);
                List<BigDecimal> values = new ArrayList<>();
                for (AxisValue categoryAxis : categoryAxes) {
                    int index = metricIndex;
                    values.add(groups.stream()
                            .filter(value -> value.category().scalar().equals(
                                    categoryAxis.scalar())
                                    && value.series().scalar().equals(seriesAxis.scalar()))
                            .findFirst().map(value -> value.metrics().get(index)).orElse(null));
                }
                String key = seriesAxes.size() == 1
                        ? metric.stable().code()
                        : metric.stable().code() + ":series-" + seriesIndex;
                String name = seriesAxes.size() == 1
                        ? metric.stable().name()
                        : metric.stable().name() + " / " + seriesAxis.label();
                series.add(new BiChartSeries(key, name, values));
            }
        }
        return new BiChartData(List.of(), categoryList, series, List.of(), Map.of());
    }

    private static List<Group> group(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiDatasetRow> rows,
            boolean allDimensions
    ) {
        List<BiChartDimensionBinding> dimensions = allDimensions
                ? chart.dimensionBindings()
                : chart.dimensionBindings().stream().filter(value ->
                        value.role() == BiChartDimensionRole.CATEGORY
                                || value.role() == BiChartDimensionRole.SERIES).toList();
        LinkedHashMap<GroupKey, List<BiDatasetRow>> grouped = new LinkedHashMap<>();
        if (dimensions.isEmpty()) {
            grouped.put(new GroupKey(List.of()), rows);
        } else {
            for (BiDatasetRow row : rows) {
                List<BiScalar> keys = new ArrayList<>();
                for (BiChartDimensionBinding binding : dimensions) {
                    BiDimensionVersion dimension = dependencies.dimension(
                                    binding.dimensionVersionId()).orElseThrow().version();
                    BiScalar scalar = row.values().get(dimension.sourceColumn());
                    keys.add(bucket(scalar, binding, dimension));
                }
                grouped.computeIfAbsent(new GroupKey(keys), ignored -> new ArrayList<>()).add(row);
            }
        }
        List<Group> result = new ArrayList<>();
        for (Map.Entry<GroupKey, List<BiDatasetRow>> entry : grouped.entrySet()) {
            List<BigDecimal> metrics = new ArrayList<>();
            for (BiChartMetricBinding binding : chart.metricBindings()) {
                metrics.add(aggregate(dependencies.metric(binding.metricVersionId())
                        .orElseThrow().version(), entry.getValue()));
            }
            AxisValue category = categoryValue(
                    chart, dependencies, entry.getKey().values());
            AxisValue series = seriesValue(chart, dependencies, entry.getKey().values());
            result.add(new Group(entry.getKey().values(), metrics, category, series));
        }
        return result;
    }

    private static List<Group> sortAndLimit(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<Group> groups
    ) {
        Comparator<Group> comparator = comparator(chart, dependencies);
        List<Group> sorted = groups.stream().sorted(comparator).toList();
        if (chart.topN() != null && sorted.size() > chart.topN()) {
            return List.copyOf(sorted.subList(0, chart.topN()));
        }
        return sorted;
    }

    private static Comparator<Group> comparator(
            BiChartVersion chart,
            BiChartDependencies dependencies
    ) {
        Comparator<Group> canonical = Comparator.comparing(
                        (Group value) -> value.category().label())
                .thenComparing(value -> value.series().label())
                .thenComparing(value -> value.category().scalar(),
                        BiResultShaper::compareCanonical)
                .thenComparing(value -> value.series().scalar(),
                        BiResultShaper::compareCanonical);
        if (chart.sort() == null) {
            return canonical;
        }
        Comparator<Group> selected;
        if (chart.sort().target() == BiChartSortTarget.METRIC) {
            int index = chart.sort().bindingOrder();
            Comparator<BigDecimal> decimal = Comparator.naturalOrder();
            if (chart.sort().direction() == BiSortDirection.DESC) {
                decimal = decimal.reversed();
            }
            decimal = chart.sort().nullOrder() == BiNullOrder.FIRST
                    ? Comparator.nullsFirst(decimal) : Comparator.nullsLast(decimal);
            selected = Comparator.comparing(value -> value.metrics().get(index), decimal);
        } else {
            int index = chart.sort().bindingOrder();
            Comparator<BiScalar> scalar = BiResultShaper::compare;
            if (chart.sort().direction() == BiSortDirection.DESC) {
                scalar = scalar.reversed();
            }
            scalar = chart.sort().nullOrder() == BiNullOrder.FIRST
                    ? Comparator.nullsFirst(scalar) : Comparator.nullsLast(scalar);
            Comparator<BiScalar> finalScalar = scalar;
            selected = Comparator.comparing(value -> {
                BiScalar item = value.dimensions().get(index);
                return item.type() == BiScalarType.NULL ? null : item;
            }, finalScalar);
        }
        return selected.thenComparing(canonical);
    }

    private static AxisValue categoryValue(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiScalar> values
    ) {
        int keyIndex = 0;
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            if (binding.role() == BiChartDimensionRole.CATEGORY) {
                BiChartDimensionDependency dependency = dependencies.dimension(
                        binding.dimensionVersionId()).orElseThrow();
                BiScalar scalar = values.get(keyIndex);
                return new AxisValue(scalar, label(scalar, dependency.version()));
            }
            if (binding.role() == BiChartDimensionRole.CATEGORY
                    || binding.role() == BiChartDimensionRole.SERIES) {
                keyIndex++;
            }
        }
        return new AxisValue(new BiScalar(BiScalarType.NULL, null), "All");
    }

    private static AxisValue seriesValue(
            BiChartVersion chart,
            BiChartDependencies dependencies,
            List<BiScalar> values
    ) {
        int keyIndex = 0;
        for (BiChartDimensionBinding binding : chart.dimensionBindings()) {
            if (binding.role() == BiChartDimensionRole.SERIES) {
                BiChartDimensionDependency dependency = dependencies.dimension(
                        binding.dimensionVersionId()).orElseThrow();
                BiScalar scalar = values.get(keyIndex);
                return new AxisValue(scalar, label(scalar, dependency.version()));
            }
            if (binding.role() == BiChartDimensionRole.CATEGORY
                    || binding.role() == BiChartDimensionRole.SERIES) {
                keyIndex++;
            }
        }
        return new AxisValue(new BiScalar(BiScalarType.NULL, null), "Value");
    }

    private static String label(BiScalar scalar, BiDimensionVersion dimension) {
        if (scalar.type() == BiScalarType.NULL) {
            return dimension.nullLabel() == null ? "(null)" : dimension.nullLabel();
        }
        if (scalar.type() == BiScalarType.DECIMAL) {
            return decimalLabel((BigDecimal) scalar.value());
        }
        return scalar.value().toString();
    }

    private static String decimalLabel(BigDecimal value) {
        BigDecimal canonical = canonicalDecimal(value);
        if (canonical.precision() > MAX_AXIS_LABEL_LENGTH) {
            throw rowError();
        }
        String label = canonical.toString();
        if (label.length() > MAX_AXIS_LABEL_LENGTH) {
            throw rowError();
        }
        return label;
    }

    private static BiScalar bucket(
            BiScalar scalar,
            BiChartDimensionBinding binding,
            BiDimensionVersion dimension
    ) {
        if (scalar.type() == BiScalarType.NULL || binding.timeGranularity() == null) {
            return canonicalScalar(scalar);
        }
        String zone = dimension.valueType() == DimensionValueType.DATE
                ? "Etc/UTC" : dimension.analysisTimeZone();
        BiTemporalBucketer bucketer = new BiTemporalBucketer(
                zone, dimension.temporalSemantics());
        LocalDate value = bucketer.bucket(scalar.value(), binding.timeGranularity());
        return new BiScalar(BiScalarType.DATE, value);
    }

    private static BigDecimal aggregate(BiMetricVersion metric, List<BiDatasetRow> rows) {
        if (metric.aggregation() == MetricAggregation.COUNT_ROWS) {
            return BigDecimal.valueOf(rows.size());
        }
        List<BiScalar> nonNull = rows.stream()
                .map(row -> row.values().get(metric.sourceColumn()))
                .filter(Objects::nonNull)
                .filter(value -> value.type() != BiScalarType.NULL)
                .toList();
        return switch (metric.aggregation()) {
            case COUNT -> BigDecimal.valueOf(nonNull.size());
            case COUNT_DISTINCT -> BigDecimal.valueOf(nonNull.stream()
                    .map(BiResultShaper::identity).collect(
                            java.util.stream.Collectors.toSet()).size());
            case SUM -> nonNull.stream().map(BiResultShaper::number)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            case AVG -> nonNull.isEmpty() ? null : nonNull.stream()
                    .map(BiResultShaper::number).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(nonNull.size()), AVERAGE_CONTEXT);
            case MIN -> nonNull.stream().map(BiResultShaper::number)
                    .min(BigDecimal::compareTo).orElse(null);
            case MAX -> nonNull.stream().map(BiResultShaper::number)
                    .max(BigDecimal::compareTo).orElse(null);
            case COUNT_ROWS -> throw new IllegalStateException("handled above");
        };
    }

    private static BiScalar identity(BiScalar scalar) {
        return canonicalScalar(scalar);
    }

    private static BiScalar canonicalScalar(BiScalar scalar) {
        return scalar.type() == BiScalarType.DECIMAL
                ? new BiScalar(BiScalarType.DECIMAL,
                canonicalDecimal((BigDecimal) scalar.value())) : scalar;
    }

    private static BigDecimal canonicalDecimal(BigDecimal value) {
        BigDecimal canonical = value.stripTrailingZeros();
        return canonical.signum() == 0 ? BigDecimal.ZERO : canonical;
    }

    private static BigDecimal number(BiScalar scalar) {
        return switch (scalar.type()) {
            case INTEGER -> BigDecimal.valueOf((Long) scalar.value());
            case DECIMAL -> (BigDecimal) scalar.value();
            default -> throw rowError();
        };
    }

    private static BiScalar metricScalar(BiMetricVersion metric, BigDecimal value) {
        if (value == null) {
            return new BiScalar(BiScalarType.NULL, null);
        }
        if (metric.resultType() == DimensionValueType.INTEGER) {
            try {
                return new BiScalar(BiScalarType.INTEGER, value.longValueExact());
            } catch (ArithmeticException exception) {
                throw rowError();
            }
        }
        return new BiScalar(BiScalarType.DECIMAL, value);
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

    private static BiScalarType outputScalarType(String type) {
        return switch (type) {
            case "string" -> BiScalarType.STRING;
            case "boolean" -> BiScalarType.BOOLEAN;
            case "integer" -> BiScalarType.INTEGER;
            case "number", "decimal" -> BiScalarType.DECIMAL;
            case "date" -> BiScalarType.DATE;
            case "datetime" -> BiScalarType.INSTANT;
            default -> throw rowError();
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compare(BiScalar left, BiScalar right) {
        if (left.type() != right.type()) {
            throw filterError();
        }
        if (left.type() == BiScalarType.DECIMAL) {
            return ((BigDecimal) left.value()).compareTo((BigDecimal) right.value());
        }
        if (left.type() == BiScalarType.NULL) {
            return 0;
        }
        return ((Comparable) left.value()).compareTo(right.value());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int compareCanonical(BiScalar left, BiScalar right) {
        int type = Integer.compare(left.type().ordinal(), right.type().ordinal());
        if (type != 0) {
            return type;
        }
        if (left.type() == BiScalarType.NULL) {
            return 0;
        }
        if (left.type() == BiScalarType.DECIMAL) {
            return ((BigDecimal) left.value()).compareTo((BigDecimal) right.value());
        }
        return ((Comparable) left.value()).compareTo(right.value());
    }

    private static BiChartResultException filterError() {
        return resultError("BI_FILTER_INVALID", "Chart filter is invalid");
    }

    private static BiChartResultException rowError() {
        return resultError("BI_CHART_RESULT_INVALID", "Chart source data is invalid");
    }

    private static BiChartResultException pointError() {
        return resultError("BI_CHART_POINT_LIMIT", "Chart result exceeds the point limit");
    }

    private static BiChartResultException resultError(String code, String message) {
        return new BiChartResultException(code, message);
    }

    private record GroupKey(List<BiScalar> values) {
        private GroupKey {
            values = Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    private record Group(
            List<BiScalar> dimensions,
            List<BigDecimal> metrics,
            AxisValue category,
            AxisValue series
    ) {
    }

    private record AxisValue(BiScalar scalar, String label) {
        private AxisValue {
            Objects.requireNonNull(scalar, "scalar");
            Objects.requireNonNull(label, "label");
        }
    }
}
