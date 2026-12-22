package io.saasforge.bi.domain.semantic;

import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.Objects;

public record BiMetricVersion(
        Long versionId,
        Long appId,
        Long metricId,
        int revisionNo,
        BiVersionStatus status,
        Long datasetId,
        Long datasetVersionId,
        String sourceColumn,
        MetricAggregation aggregation,
        DimensionValueType resultType,
        String displayFormat,
        String currencyOrUnit,
        MetricEmptyValuePolicy emptyValuePolicy,
        String contentDigest,
        BiValidationResult validation,
        BiVersionAudit audit,
        long versionNo
) {

    private static final int MAX_SOURCE_COLUMN = 128;
    private static final int MAX_FORMAT = 120;
    private static final int MAX_UNIT = 64;

    public BiMetricVersion {
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(metricId, "metricId");
        BiContractSupport.requirePositive(revisionNo, "revisionNo");
        Objects.requireNonNull(status, "status");
        BiContractSupport.requirePositive(datasetId, "datasetId");
        BiContractSupport.requirePositive(datasetVersionId, "datasetVersionId");
        Objects.requireNonNull(aggregation, "aggregation");
        Objects.requireNonNull(resultType, "resultType");
        Objects.requireNonNull(emptyValuePolicy, "emptyValuePolicy");
        sourceColumn = normalizeSource(sourceColumn, aggregation);
        displayFormat = boundedTrimmed(displayFormat, MAX_FORMAT, "displayFormat");
        currencyOrUnit = boundedTrimmed(currencyOrUnit, MAX_UNIT, "currencyOrUnit");
        requireMatrix(aggregation, resultType, emptyValuePolicy);
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        BiContractSupport.requireValidation(contentDigest, validation, status);
        Objects.requireNonNull(audit, "audit").validateFor(status, validation);
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static BiMetricVersion draft(
            Long versionId,
            Long appId,
            Long metricId,
            int revisionNo,
            Long datasetId,
            Long datasetVersionId,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy,
            Long actorId,
            Instant now
    ) {
        String digest = contentDigest(
                datasetId, datasetVersionId, sourceColumn, aggregation, resultType,
                displayFormat, currencyOrUnit, emptyValuePolicy);
        return new BiMetricVersion(
                versionId, appId, metricId, revisionNo, BiVersionStatus.DRAFT,
                datasetId, datasetVersionId, sourceColumn, aggregation, resultType,
                displayFormat, currencyOrUnit, emptyValuePolicy, digest, null,
                BiVersionAudit.created(actorId, now), 0L);
    }

    public BiMetricVersion seal(BiValidationResult result, Long actorId, Instant now) {
        requireDraft();
        BiContractSupport.requirePositive(actorId, "actorId");
        requireValidation(result, now);
        if (!result.valid()) {
            throw new IllegalStateException("Metric installation requires successful validation");
        }
        if (!audit.createdBy().equals(actorId)) {
            throw new IllegalArgumentException("installation actor differs from creator");
        }
        return copy(BiVersionStatus.SEALED, result,
                audit.maintainedBy(actorId, now), versionNo);
    }

    public BiMetricVersion cloneDraft(
            Long newVersionId,
            int newRevisionNo,
            Long actorId,
            Instant now
    ) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only current PUBLISHED Metric can be cloned");
        }
        return draft(
                newVersionId, appId, metricId, newRevisionNo, datasetId,
                datasetVersionId, sourceColumn, aggregation, resultType,
                displayFormat, currencyOrUnit, emptyValuePolicy, actorId, now);
    }

    public BiMetricVersion edit(
            Long newDatasetId,
            Long newDatasetVersionId,
            String newSourceColumn,
            MetricAggregation newAggregation,
            DimensionValueType newResultType,
            String newDisplayFormat,
            String newCurrencyOrUnit,
            MetricEmptyValuePolicy newEmptyValuePolicy,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        BiContractSupport.requirePositive(actorId, "actorId");
        requireMonotonic(now);
        BiMetricVersion edited = draft(
                versionId, appId, metricId, revisionNo, newDatasetId,
                newDatasetVersionId, newSourceColumn, newAggregation, newResultType,
                newDisplayFormat, newCurrencyOrUnit, newEmptyValuePolicy,
                audit.createdBy(), audit.createdAt());
        return new BiMetricVersion(
                edited.versionId, edited.appId, edited.metricId, edited.revisionNo,
                edited.status, edited.datasetId, edited.datasetVersionId,
                edited.sourceColumn, edited.aggregation, edited.resultType,
                edited.displayFormat, edited.currencyOrUnit, edited.emptyValuePolicy,
                edited.contentDigest, null,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public BiMetricVersion withValidation(BiValidationResult result, Long actorId, Instant updatedAt) {
        requireDraft();
        requireValidation(result, updatedAt);
        return copy(
                status, result,
                audit.maintainedBy(actorId, updatedAt),
                versionNo + 1L);
    }

    public BiMetricVersion publish(Long actorId, Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (validation == null || !validation.valid()
                || !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalStateException("Metric publication requires successful validation");
        }
        return copy(
                BiVersionStatus.PUBLISHED, validation,
                audit.publishedBy(actorId, now),
                versionNo);
    }

    public BiMetricVersion archive(Long actorId, Instant now) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only PUBLISHED Metric can be archived");
        }
        requireMonotonic(now);
        return copy(
                BiVersionStatus.ARCHIVED, validation,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public BiMetricVersion restorePublished(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only archived Metric can be restored");
        requireMonotonic(now);
        return copy(BiVersionStatus.PUBLISHED, validation, audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public BiMetricVersion withdraw(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only archived Metric can be withdrawn");
        requireMonotonic(now);
        return copy(BiVersionStatus.WITHDRAWN, validation, audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public String recalculateContentDigest() {
        return contentDigest(
                datasetId, datasetVersionId, sourceColumn, aggregation, resultType,
                displayFormat, currencyOrUnit, emptyValuePolicy);
    }

    private BiMetricVersion copy(
            BiVersionStatus newStatus,
            BiValidationResult newValidation,
            BiVersionAudit newAudit,
            long newVersionNo
    ) {
        return new BiMetricVersion(
                versionId, appId, metricId, revisionNo, newStatus,
                datasetId, datasetVersionId, sourceColumn, aggregation, resultType,
                displayFormat, currencyOrUnit, emptyValuePolicy, contentDigest,
                newValidation, newAudit, newVersionNo);
    }

    private void requireValidation(BiValidationResult result, Instant updatedAt) {
        Objects.requireNonNull(result, "result");
        requireMonotonic(updatedAt);
        if (updatedAt.isBefore(result.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        if (!contentDigest.equals(result.validatedDigest())) {
            throw new IllegalArgumentException("validatedDigest must match contentDigest");
        }
    }

    private void requireDraft() {
        if (status != BiVersionStatus.DRAFT) {
            throw new IllegalStateException("Metric version must be DRAFT");
        }
    }

    private void requireMonotonic(Instant now) {
        Objects.requireNonNull(now, "updatedAt");
        if (now.isBefore(audit.updatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede prior updatedAt");
        }
    }

    private static String contentDigest(
            Long datasetId,
            Long datasetVersionId,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
        return BiContentDigest.sha256(
                "bi-metric-definition-v1", datasetId, datasetVersionId, sourceColumn,
                aggregation, resultType, displayFormat, currencyOrUnit, emptyValuePolicy);
    }

    private static String normalizeSource(String sourceColumn, MetricAggregation aggregation) {
        if (aggregation == MetricAggregation.COUNT_ROWS) {
            if (sourceColumn != null) {
                throw new IllegalArgumentException("COUNT_ROWS must not declare sourceColumn");
            }
            return null;
        }
        if (sourceColumn == null || sourceColumn.isBlank()
                || !sourceColumn.equals(sourceColumn.trim())
                || sourceColumn.length() > MAX_SOURCE_COLUMN) {
            throw new IllegalArgumentException(aggregation + " requires sourceColumn");
        }
        return sourceColumn;
    }

    private static void requireMatrix(
            MetricAggregation aggregation,
            DimensionValueType resultType,
            MetricEmptyValuePolicy emptyValuePolicy
    ) {
        switch (aggregation) {
            case COUNT_ROWS, COUNT, COUNT_DISTINCT -> {
                if (resultType != DimensionValueType.INTEGER
                        || emptyValuePolicy != MetricEmptyValuePolicy.ZERO) {
                    throw new IllegalArgumentException("count metric result/empty policy is invalid");
                }
            }
            case SUM -> {
                requireNumeric(resultType, aggregation);
                if (emptyValuePolicy != MetricEmptyValuePolicy.ZERO) {
                    throw new IllegalArgumentException("SUM requires ZERO empty policy");
                }
            }
            case AVG -> {
                if (resultType != DimensionValueType.DECIMAL
                        || emptyValuePolicy != MetricEmptyValuePolicy.NULL) {
                    throw new IllegalArgumentException("AVG requires DECIMAL and NULL");
                }
            }
            case MIN, MAX -> {
                requireNumeric(resultType, aggregation);
                if (emptyValuePolicy != MetricEmptyValuePolicy.NULL) {
                    throw new IllegalArgumentException(aggregation + " requires NULL empty policy");
                }
            }
        }
    }

    private static void requireNumeric(
            DimensionValueType resultType,
            MetricAggregation aggregation
    ) {
        if (resultType != DimensionValueType.INTEGER
                && resultType != DimensionValueType.DECIMAL) {
            throw new IllegalArgumentException(aggregation + " requires numeric resultType");
        }
    }

    private static String boundedTrimmed(String value, int max, String field) {
        if (value == null) {
            return null;
        }
        if (value.isBlank() || !value.equals(value.trim()) || value.length() > max) {
            throw new IllegalArgumentException(field + " is invalid");
        }
        return value;
    }
}
