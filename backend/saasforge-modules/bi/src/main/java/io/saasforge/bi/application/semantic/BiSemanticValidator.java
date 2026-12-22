package io.saasforge.bi.application.semantic;

import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.application.common.BiDependencyAdmission;

import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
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
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class BiSemanticValidator {

    private static final int MAX_ISSUES = 100;
    private static final Set<DimensionFilterOperator> SIMPLE_FILTERS = EnumSet.of(
            DimensionFilterOperator.EQ,
            DimensionFilterOperator.IN,
            DimensionFilterOperator.IS_NULL);
    private static final Set<String> NUMERIC_SCHEMA_TYPES = Set.of(
            "integer", "number", "decimal");

    private final BiDatasetSchemaContract schemaContract;
    private final Clock clock;

    public BiSemanticValidator(BiDatasetSchemaContract schemaContract, Clock clock) {
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public BiValidationResult validateDimension(BiDimension stable, BiDimensionVersion version,
            BiDataset dataset, BiDatasetVersion datasetVersion) {
        return validateDimension(stable, version, dataset, datasetVersion, BiDependencySelection.CURRENT);
    }

    public BiValidationResult validateDimension(
            BiDimension stable,
            BiDimensionVersion version,
            BiDataset dataset,
            BiDatasetVersion datasetVersion,
            BiDependencyAdmission selection
    ) {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(datasetVersion, "datasetVersion");
        Issues issues = new Issues();
        validateDependency(
                stable.appId(), stable.id(), stable.datasetId(),
                version.appId(), version.dimensionId(), version.datasetId(),
                version.datasetVersionId(), dataset, datasetVersion, selection, issues);
        if (!version.contentDigest().equals(version.recalculateContentDigest())) {
            issues.add("BI_SEMANTIC_DIGEST_INVALID",
                    "Semantic definition digest is invalid", "digest");
        }
        BiDatasetSchemaContract.OutputColumn source = source(
                datasetVersion, version.sourceColumn(), version.valueType(), issues);
        if (source != null) {
            DimensionValueType actual = dimensionType(source.type());
            if (actual == null || actual != version.valueType()) {
                issues.add("BI_SEMANTIC_SOURCE_TYPE_MISMATCH",
                        "Semantic source type is incompatible", "source");
            }
        }
        validateDimensionRules(version, issues);
        return result(version.contentDigest(), issues);
    }

    public BiValidationResult validateMetric(BiMetric stable, BiMetricVersion version,
            BiDataset dataset, BiDatasetVersion datasetVersion) {
        return validateMetric(stable, version, dataset, datasetVersion, BiDependencySelection.CURRENT);
    }

    public BiValidationResult validateMetric(
            BiMetric stable,
            BiMetricVersion version,
            BiDataset dataset,
            BiDatasetVersion datasetVersion,
            BiDependencyAdmission selection
    ) {
        Objects.requireNonNull(stable, "stable");
        Objects.requireNonNull(version, "version");
        Objects.requireNonNull(dataset, "dataset");
        Objects.requireNonNull(datasetVersion, "datasetVersion");
        Issues issues = new Issues();
        validateDependency(
                stable.appId(), stable.id(), stable.datasetId(),
                version.appId(), version.metricId(), version.datasetId(),
                version.datasetVersionId(), dataset, datasetVersion, selection, issues);
        if (!version.contentDigest().equals(version.recalculateContentDigest())) {
            issues.add("BI_SEMANTIC_DIGEST_INVALID",
                    "Semantic definition digest is invalid", "digest");
        }
        BiDatasetSchemaContract.OutputColumn source = null;
        if (version.aggregation() != MetricAggregation.COUNT_ROWS) {
            source = source(datasetVersion, version.sourceColumn(), null, issues);
        } else {
            parseSchema(datasetVersion, issues);
        }
        validateMetricRules(version.sourceColumn(), version.aggregation(), version.resultType(),
                version.emptyValuePolicy(), source, issues);
        return result(version.contentDigest(), issues);
    }

    public List<BiValidationIssue> validateMetricConfiguration(
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            MetricEmptyValuePolicy emptyValuePolicy,
            BiDatasetVersion datasetVersion
    ) {
        Issues issues = new Issues();
        BiDatasetSchemaContract.OutputColumn source = null;
        if (aggregation == MetricAggregation.COUNT_ROWS) {
            parseSchema(datasetVersion, issues);
        } else {
            source = source(datasetVersion, sourceColumn, null, issues);
        }
        validateMetricRules(sourceColumn, aggregation, resultType, emptyValuePolicy, source, issues);
        return issues.values();
    }

    private void validateDependency(
            Long stableAppId,
            Long stableId,
            Long stableDatasetId,
            Long versionAppId,
            Long versionParentId,
            Long versionDatasetId,
            Long versionDatasetVersionId,
            BiDataset dataset,
            BiDatasetVersion datasetVersion,
            BiDependencyAdmission selection,
            Issues issues
    ) {
        Objects.requireNonNull(selection, "selection");
        boolean changed = !stableAppId.equals(versionAppId)
                || !stableId.equals(versionParentId)
                || !stableDatasetId.equals(versionDatasetId)
                || !stableAppId.equals(dataset.appId())
                || !stableDatasetId.equals(dataset.id())
                || !versionAppId.equals(datasetVersion.appId())
                || !versionDatasetId.equals(datasetVersion.datasetId())
                || !versionDatasetVersionId.equals(datasetVersion.versionId())
                || !selection.accepts(dataset.enabled(), dataset.currentPublishedVersionId(),
                        versionDatasetVersionId, datasetVersion.status())
                || !datasetVersion.contentDigest().equals(
                        datasetVersion.recalculateContentDigest());
        if (changed) {
            issues.add("BI_SEMANTIC_DATASET_CHANGED",
                    "Semantic Dataset dependency changed", "dataset");
        }
    }

    private BiDatasetSchemaContract.OutputColumn source(
            BiDatasetVersion datasetVersion,
            String sourceColumn,
            DimensionValueType requestedType,
            Issues issues
    ) {
        if (requestedType == DimensionValueType.DATETIME) {
            try {
                if (schemaContract.declaresOffsetFreeDatetime(
                        datasetVersion.outputSchemaSnapshot(), sourceColumn)) {
                    issues.add("BI_DATETIME_OFFSET_REQUIRED",
                            "DATETIME source must be offset-aware", "source");
                }
            } catch (RuntimeException exception) {
                // The strict schema parse below owns the bounded schema issue.
            }
        }
        BiDatasetSchemaContract.ValidatedSchemas schemas = parseSchema(datasetVersion, issues);
        if (schemas == null) {
            return null;
        }
        List<BiDatasetSchemaContract.OutputColumn> matches = schemas.columns().stream()
                .filter(column -> column.name().equals(sourceColumn))
                .toList();
        if (matches.size() != 1) {
            issues.add("BI_SEMANTIC_SOURCE_MISSING",
                    "Semantic source is missing", "source");
            return null;
        }
        return matches.getFirst();
    }

    private BiDatasetSchemaContract.ValidatedSchemas parseSchema(
            BiDatasetVersion datasetVersion,
            Issues issues
    ) {
        try {
            return schemaContract.validate(
                    datasetVersion.parameterSchemaSnapshot(),
                    datasetVersion.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            issues.add("BI_DATASET_SCHEMA_INVALID",
                    "Governed Dataset Schema is invalid", "schema");
            return null;
        }
    }

    private static void validateDimensionRules(
            BiDimensionVersion version,
            Issues issues
    ) {
        boolean timeType = version.valueType() == DimensionValueType.DATE
                || version.valueType() == DimensionValueType.DATETIME;
        if ((version.semanticType() == DimensionSemanticType.TIME && !timeType)
                || (version.semanticType() == DimensionSemanticType.TIME
                && version.timeGranularities().isEmpty())
                || (version.semanticType() != DimensionSemanticType.TIME
                && !version.timeGranularities().isEmpty())
                || (version.valueType() == DimensionValueType.DATETIME
                && version.semanticType() == DimensionSemanticType.TIME
                && version.analysisTimeZone() == null)) {
            issues.add("BI_SEMANTIC_TIME_INVALID",
                    "Semantic time configuration is invalid", "time");
        }
        Set<DimensionFilterOperator> allowed = switch (version.valueType()) {
            case STRING, BOOLEAN -> SIMPLE_FILTERS;
            case DATE, DATETIME, INTEGER, DECIMAL ->
                    EnumSet.allOf(DimensionFilterOperator.class);
        };
        if (version.allowedFilterOperators().isEmpty()
                || !allowed.containsAll(version.allowedFilterOperators())) {
            issues.add("BI_SEMANTIC_FILTER_INVALID",
                    "Semantic filter configuration is invalid", "filters");
        }
    }

    private static void validateMetricRules(
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            MetricEmptyValuePolicy emptyValuePolicy,
            BiDatasetSchemaContract.OutputColumn source,
            Issues issues
    ) {
        boolean invalid = switch (aggregation) {
            case COUNT_ROWS -> sourceColumn != null
                    || resultType != DimensionValueType.INTEGER
                    || emptyValuePolicy != MetricEmptyValuePolicy.ZERO;
            case COUNT, COUNT_DISTINCT -> source == null
                    || resultType != DimensionValueType.INTEGER
                    || emptyValuePolicy != MetricEmptyValuePolicy.ZERO;
            case SUM -> source == null || !NUMERIC_SCHEMA_TYPES.contains(source.type())
                    || resultType != numericType(source.type())
                    || emptyValuePolicy != MetricEmptyValuePolicy.ZERO;
            case AVG -> source == null || !NUMERIC_SCHEMA_TYPES.contains(source.type())
                    || resultType != DimensionValueType.DECIMAL
                    || emptyValuePolicy != MetricEmptyValuePolicy.NULL;
            case MIN, MAX -> source == null || !NUMERIC_SCHEMA_TYPES.contains(source.type())
                    || resultType != numericType(source.type())
                    || emptyValuePolicy != MetricEmptyValuePolicy.NULL;
        };
        if (invalid) {
            issues.add("BI_METRIC_AGGREGATION_INVALID",
                    "Metric aggregation configuration is invalid", "aggregation");
        }
    }

    private BiValidationResult result(String digest, Issues issues) {
        return new BiValidationResult(
                issues.values().isEmpty(), digest, issues.values(), clock.instant());
    }

    private static DimensionValueType dimensionType(String schemaType) {
        return switch (schemaType) {
            case "string" -> DimensionValueType.STRING;
            case "boolean" -> DimensionValueType.BOOLEAN;
            case "integer" -> DimensionValueType.INTEGER;
            case "number", "decimal" -> DimensionValueType.DECIMAL;
            case "date" -> DimensionValueType.DATE;
            case "datetime" -> DimensionValueType.DATETIME;
            default -> null;
        };
    }

    private static DimensionValueType numericType(String schemaType) {
        return "integer".equals(schemaType)
                ? DimensionValueType.INTEGER : DimensionValueType.DECIMAL;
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
