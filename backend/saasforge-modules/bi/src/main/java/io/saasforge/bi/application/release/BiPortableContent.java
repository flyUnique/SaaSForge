package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.chart.BiChartDimensionRole;
import io.saasforge.bi.domain.chart.BiChartMetricRole;
import io.saasforge.bi.domain.chart.BiChartSort;
import io.saasforge.bi.domain.chart.BiChartStyle;
import io.saasforge.bi.domain.chart.BiChartType;
import io.saasforge.bi.domain.dashboard.BiDashboardFilter;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dashboard.BiDashboardRendererSpec;
import io.saasforge.bi.domain.dataset.BiDataScopeEnforcement;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Complete authored definitions. References use stable qualified codes and source version ordinals. */
public final class BiPortableContent {
    private BiPortableContent() { }

    public record Parent(String code, String name, String description, boolean enabled) {
        public Parent {
            BiContractSupport.requireCode(code, "code");
            BiContractSupport.requireText(name, "name");
        }
    }

    public record Reference(String resourceType, String resourceCode, int revisionNo) {
        public Reference {
            BiContractSupport.requireText(resourceType, "resourceType");
            BiContractSupport.requireText(resourceCode, "resourceCode");
            BiContractSupport.requirePositive(revisionNo, "revisionNo");
        }
    }

    public record Dataset(Parent parent, int sourceRevision, Reference query, String parameterSchema,
                          String outputSchema, List<ParameterBinding> parameterBindings,
                          String dataScopeResourceCode, BiDataScopeEnforcement dataScopeEnforcement,
                          String securityContractDigest, int maxRows, int timeoutSeconds, int cacheTtlSeconds) {
        public Dataset {
            validateParent(parent, sourceRevision);
            dependency(query, "EXCHANGE_QUERY_VERSION");
            BiContractSupport.requireText(parameterSchema, "parameterSchema");
            BiContractSupport.requireText(outputSchema, "outputSchema");
            parameterBindings = Objects.requireNonNull(parameterBindings, "parameterBindings").stream()
                    .map(binding -> Objects.requireNonNull(binding, "parameterBinding"))
                    .sorted(Comparator.comparing(ParameterBinding::parameterName)).toList();
            BiContractSupport.requireText(dataScopeResourceCode, "dataScopeResourceCode");
            Objects.requireNonNull(dataScopeEnforcement);
            BiContractSupport.requireDigest(securityContractDigest, "securityContractDigest");
            BiContractSupport.requirePositive(maxRows, "maxRows");
            BiContractSupport.requirePositive(timeoutSeconds, "timeoutSeconds");
            if (cacheTtlSeconds < 60 || cacheTtlSeconds > 300) throw new IllegalArgumentException("BI_PORTABLE_CACHE_TTL_INVALID");
        }
    }

    public record Dimension(Parent parent, int sourceRevision, Reference dataset, String sourceColumn,
                            DimensionValueType valueType, DimensionSemanticType semanticType,
                            List<TimeGranularity> timeGranularities, String analysisTimeZone,
                            TemporalSemantics temporalSemantics, List<DimensionFilterOperator> allowedFilterOperators,
                            String nullLabel, String displayFormat, String defaultSort) {
        public Dimension {
            validateParent(parent, sourceRevision);
            dependency(dataset, "BI_DATASET_VERSION");
            BiContractSupport.requireText(sourceColumn, "sourceColumn");
            Objects.requireNonNull(valueType);
            Objects.requireNonNull(semanticType);
            Objects.requireNonNull(temporalSemantics);
            timeGranularities = List.copyOf(timeGranularities);
            allowedFilterOperators = List.copyOf(allowedFilterOperators);
        }
    }

    public record Metric(Parent parent, int sourceRevision, Reference dataset, String sourceColumn,
                         MetricAggregation aggregation, DimensionValueType resultType, String displayFormat,
                         String currencyOrUnit, MetricEmptyValuePolicy emptyValuePolicy) {
        public Metric {
            validateParent(parent, sourceRevision);
            dependency(dataset, "BI_DATASET_VERSION");
            if (aggregation != MetricAggregation.COUNT_ROWS) BiContractSupport.requireText(sourceColumn, "sourceColumn");
            else if (sourceColumn != null) throw new IllegalArgumentException("BI_PORTABLE_COUNT_ROWS_SOURCE_INVALID");
            Objects.requireNonNull(aggregation);
            Objects.requireNonNull(resultType);
            Objects.requireNonNull(emptyValuePolicy);
        }
    }

    public record DimensionBinding(Reference dimension, BiChartDimensionRole role, int orderNo, TimeGranularity timeGranularity) {
        public DimensionBinding {
            dependency(dimension, "BI_DIMENSION");
            Objects.requireNonNull(role);
            BiContractSupport.requireNonNegative(orderNo, "orderNo");
        }
    }

    public record MetricBinding(Reference metric, BiChartMetricRole role, int orderNo) {
        public MetricBinding {
            dependency(metric, "BI_METRIC_VERSION");
            Objects.requireNonNull(role);
            BiContractSupport.requireNonNegative(orderNo, "orderNo");
        }
    }

    public record Chart(Parent parent, int sourceRevision, Reference dataset, BiChartType chartType,
                        List<DimensionBinding> dimensionBindings, List<MetricBinding> metricBindings,
                        BiChartSort sort, Integer topN, BiChartStyle style) {
        public Chart {
            validateParent(parent, sourceRevision);
            dependency(dataset, "BI_DATASET_VERSION");
            Objects.requireNonNull(chartType);
            Objects.requireNonNull(style);
            dimensionBindings = List.copyOf(dimensionBindings);
            metricBindings = List.copyOf(metricBindings);
        }
    }

    public record Widget(String widgetKey, Reference chart, int x, int y, int w, int h, int minW, int minH,
                         String titleOverride, boolean visible, Integer refreshSeconds) {
        public Widget {
            BiContractSupport.requireText(widgetKey, "widgetKey");
            dependency(chart, "BI_CHART");
        }
    }

    public record FilterBinding(String filterKey, String widgetKey, Reference chart, Reference dimension, String queryParameterName) {
        public FilterBinding {
            BiContractSupport.requireText(filterKey, "filterKey");
            BiContractSupport.requireText(widgetKey, "widgetKey");
            dependency(chart, "BI_CHART");
            if ((dimension == null) == (queryParameterName == null)) throw new IllegalArgumentException("BI_PORTABLE_FILTER_TARGET_INVALID");
            if (dimension != null) dependency(dimension, "BI_DIMENSION");
            if (queryParameterName != null) BiContractSupport.requireText(queryParameterName, "queryParameterName");
        }
    }

    /** String carriers keep integers, decimal scale and temporal types exact across JSON implementations. */
    public record Scalar(BiScalarType type,String value) {
        public Scalar {
            Objects.requireNonNull(type,"type");
            nativeValue(type,value);
        }

        public static Scalar fromNative(BiScalar scalar) {
            Objects.requireNonNull(scalar,"scalar");
            return new Scalar(scalar.type(),scalar.value()==null?null:scalar.value() instanceof BigDecimal number?number.toPlainString():scalar.value().toString());
        }

        public BiScalar toNative() { return new BiScalar(type,nativeValue(type,value)); }

        private static Object nativeValue(BiScalarType type,String value) {
            if (type==BiScalarType.NULL) {
                if (value!=null) throw new IllegalArgumentException("NULL scalar requires an absent value");
                return null;
            }
            Objects.requireNonNull(value,"value");
            return switch (type) {
                case NULL -> throw new IllegalStateException("unreachable NULL scalar");
                case STRING -> value;
                case BOOLEAN -> {
                    if (!"true".equals(value) && !"false".equals(value)) throw new IllegalArgumentException("invalid BOOLEAN scalar");
                    yield Boolean.valueOf(value);
                }
                case INTEGER -> Long.valueOf(value);
                case DECIMAL -> new BigDecimal(value);
                case DATE -> LocalDate.parse(value);
                case INSTANT -> Instant.parse(value);
            };
        }
    }

    public record Filter(String filterKey,String label,DimensionValueType valueType,DimensionFilterOperator operator,
            boolean required,Scalar defaultValue) {
        public Filter { new BiDashboardFilter(filterKey,label,valueType,operator,required,defaultValue==null?null:defaultValue.toNative()); }
        public BiDashboardFilter toNative() { return new BiDashboardFilter(filterKey,label,valueType,operator,required,defaultValue==null?null:defaultValue.toNative()); }
        public static Filter fromNative(BiDashboardFilter filter) {
            return new Filter(filter.filterKey(),filter.label(),filter.valueType(),filter.operator(),filter.required(),
                    filter.defaultValue()==null?null:Scalar.fromNative(filter.defaultValue()));
        }
    }

    public record ParameterBinding(String parameterName, DatasetParameterBindingType bindingType, Scalar fixedValue,
                                   String viewerFilterKey, boolean required, Scalar defaultValue) {
        public ParameterBinding {
            new DatasetParameterBinding(parameterName, bindingType, fixedValue == null ? null : fixedValue.toNative(),
                    viewerFilterKey, required, defaultValue == null ? null : defaultValue.toNative());
        }

        public DatasetParameterBinding toNative() {
            return new DatasetParameterBinding(parameterName, bindingType, fixedValue == null ? null : fixedValue.toNative(),
                    viewerFilterKey, required, defaultValue == null ? null : defaultValue.toNative());
        }

        public static ParameterBinding fromNative(DatasetParameterBinding value) {
            return new ParameterBinding(value.parameterName(), value.bindingType(),
                    value.fixedValue() == null ? null : Scalar.fromNative(value.fixedValue()), value.viewerFilterKey(), value.required(),
                    value.defaultValue() == null ? null : Scalar.fromNative(value.defaultValue()));
        }
    }

    public record Dashboard(Parent parent, int sourceRevision, boolean isDefault, int displayOrder,
                            String title, String subtitle, String description, String viewPermissionCode,
                            BiDashboardRendererSpec rendererSpec, int gridColumns, int rowHeight, int gridGap,
                            List<Widget> widgets, List<Filter> filters, List<FilterBinding> filterBindings) {
        public Dashboard {
            validateParent(parent, sourceRevision);
            BiContractSupport.requireNonNegative(displayOrder, "displayOrder");
            if (isDefault && !parent.enabled()) throw new IllegalArgumentException("default dashboard must be enabled");
            BiContractSupport.requireText(title, "title");
            if (viewPermissionCode != null) BiContractSupport.requireText(viewPermissionCode, "viewPermissionCode");
            Objects.requireNonNull(rendererSpec);
            widgets = List.copyOf(widgets);
            filters = List.copyOf(filters);
            filterBindings = List.copyOf(filterBindings);
        }
    }
    private static void validateParent(Parent value, int revision) {
        Objects.requireNonNull(value, "parent");
        BiContractSupport.requirePositive(revision, "sourceRevision");
    }

    private static void dependency(Reference value, String type) {
        Objects.requireNonNull(value);
        if (!type.equals(value.resourceType())) throw new IllegalArgumentException("BI_PORTABLE_DEPENDENCY_TYPE_INVALID");
    }
}
