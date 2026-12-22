package io.saasforge.bi.domain.semantic;

import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record BiDimensionVersion(
        Long versionId,
        Long appId,
        Long dimensionId,
        int revisionNo,
        BiVersionStatus status,
        Long datasetId,
        Long datasetVersionId,
        String sourceColumn,
        DimensionValueType valueType,
        DimensionSemanticType semanticType,
        List<TimeGranularity> timeGranularities,
        String analysisTimeZone,
        TemporalSemantics temporalSemantics,
        List<DimensionFilterOperator> allowedFilterOperators,
        String nullLabel,
        String displayFormat,
        String defaultSort,
        String contentDigest,
        BiValidationResult validation,
        BiVersionAudit audit,
        long versionNo
) {

    private static final int MAX_SOURCE_COLUMN = 128;
    private static final int MAX_LABEL = 120;
    private static final int MAX_FORMAT = 120;
    private static final Set<DimensionFilterOperator> SIMPLE_FILTERS = EnumSet.of(
            DimensionFilterOperator.EQ,
            DimensionFilterOperator.IN,
            DimensionFilterOperator.IS_NULL);
    private static final Set<DimensionFilterOperator> ORDERED_FILTERS = EnumSet.allOf(
            DimensionFilterOperator.class);

    public BiDimensionVersion {
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(dimensionId, "dimensionId");
        BiContractSupport.requirePositive(revisionNo, "revisionNo");
        Objects.requireNonNull(status, "status");
        BiContractSupport.requirePositive(datasetId, "datasetId");
        BiContractSupport.requirePositive(datasetVersionId, "datasetVersionId");
        sourceColumn = boundedTrimmed(sourceColumn, MAX_SOURCE_COLUMN, "sourceColumn", false);
        Objects.requireNonNull(valueType, "valueType");
        Objects.requireNonNull(semanticType, "semanticType");
        timeGranularities = canonical(timeGranularities, TimeGranularity.class,
                "timeGranularities");
        Objects.requireNonNull(temporalSemantics, "temporalSemantics");
        if (temporalSemantics != TemporalSemantics.ISO_V1) {
            throw new IllegalArgumentException("unsupported temporalSemantics");
        }
        allowedFilterOperators = canonical(
                allowedFilterOperators, DimensionFilterOperator.class,
                "allowedFilterOperators");
        requireTimeSemantics(valueType, semanticType, timeGranularities, analysisTimeZone);
        requireFilters(valueType, allowedFilterOperators);
        nullLabel = boundedTrimmed(nullLabel, MAX_LABEL, "nullLabel", true);
        displayFormat = boundedTrimmed(displayFormat, MAX_FORMAT, "displayFormat", true);
        if (defaultSort != null && !"ASC".equals(defaultSort) && !"DESC".equals(defaultSort)) {
            throw new IllegalArgumentException("defaultSort must be ASC or DESC");
        }
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        BiContractSupport.requireValidation(contentDigest, validation, status);
        Objects.requireNonNull(audit, "audit").validateFor(status, validation);
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static BiDimensionVersion draft(
            Long versionId,
            Long appId,
            Long dimensionId,
            int revisionNo,
            Long datasetId,
            Long datasetVersionId,
            String sourceColumn,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort,
            Long actorId,
            Instant now
    ) {
        List<TimeGranularity> granularities = canonical(
                timeGranularities, TimeGranularity.class, "timeGranularities");
        List<DimensionFilterOperator> operators = canonical(
                allowedFilterOperators, DimensionFilterOperator.class,
                "allowedFilterOperators");
        String digest = contentDigest(
                datasetId, datasetVersionId, sourceColumn, valueType, semanticType,
                granularities, analysisTimeZone, temporalSemantics, operators,
                nullLabel, displayFormat, defaultSort);
        return new BiDimensionVersion(
                versionId, appId, dimensionId, revisionNo, BiVersionStatus.DRAFT,
                datasetId, datasetVersionId, sourceColumn, valueType, semanticType,
                granularities, analysisTimeZone, temporalSemantics, operators, nullLabel,
                displayFormat, defaultSort, digest, null,
                BiVersionAudit.created(actorId, now), 0L);
    }

    public BiDimensionVersion seal(BiValidationResult result, Long actorId, Instant now) {
        requireDraft();
        requireValidation(result, now);
        if (!result.valid()) throw new IllegalStateException("Dimension installation requires successful validation");
        if (!audit.createdBy().equals(actorId)) throw new IllegalArgumentException("installation actor differs from creator");
        return copy(BiVersionStatus.SEALED, result,
                audit.maintainedBy(actorId, now), versionNo);
    }

    public BiDimensionVersion restorePublished(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Dimension can be restored");
        requireMonotonic(now);
        return copy(BiVersionStatus.PUBLISHED, validation,
                audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public BiDimensionVersion withdraw(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Dimension can be withdrawn");
        requireMonotonic(now);
        return copy(BiVersionStatus.WITHDRAWN, validation,
                audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public BiDimensionVersion cloneDraft(
            Long newVersionId,
            int newRevisionNo,
            Long actorId,
            Instant now
    ) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only current PUBLISHED Dimension can be cloned");
        }
        return draft(
                newVersionId, appId, dimensionId, newRevisionNo, datasetId,
                datasetVersionId, sourceColumn, valueType, semanticType,
                timeGranularities, analysisTimeZone, temporalSemantics,
                allowedFilterOperators, nullLabel, displayFormat, defaultSort, actorId, now);
    }

    public BiDimensionVersion edit(
            Long newDatasetId,
            Long newDatasetVersionId,
            String newSourceColumn,
            DimensionValueType newValueType,
            DimensionSemanticType newSemanticType,
            List<TimeGranularity> newTimeGranularities,
            String newAnalysisTimeZone,
            TemporalSemantics newTemporalSemantics,
            List<DimensionFilterOperator> newAllowedFilterOperators,
            String newNullLabel,
            String newDisplayFormat,
            String newDefaultSort,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        BiContractSupport.requirePositive(actorId, "actorId");
        requireMonotonic(now);
        BiDimensionVersion edited = draft(
                versionId, appId, dimensionId, revisionNo, newDatasetId,
                newDatasetVersionId, newSourceColumn, newValueType, newSemanticType,
                newTimeGranularities, newAnalysisTimeZone, newTemporalSemantics,
                newAllowedFilterOperators, newNullLabel, newDisplayFormat,
                newDefaultSort, audit.createdBy(), audit.createdAt());
        return new BiDimensionVersion(
                edited.versionId, edited.appId, edited.dimensionId, edited.revisionNo,
                edited.status, edited.datasetId, edited.datasetVersionId,
                edited.sourceColumn, edited.valueType, edited.semanticType,
                edited.timeGranularities, edited.analysisTimeZone,
                edited.temporalSemantics, edited.allowedFilterOperators,
                edited.nullLabel, edited.displayFormat, edited.defaultSort,
                edited.contentDigest, null,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public BiDimensionVersion withValidation(BiValidationResult result, Long actorId, Instant updatedAt) {
        requireDraft();
        requireValidation(result, updatedAt);
        return copy(
                status, result,
                audit.maintainedBy(actorId, updatedAt),
                versionNo + 1L);
    }

    public BiDimensionVersion publish(Long actorId, Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (validation == null || !validation.valid()
                || !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalStateException("Dimension publication requires successful validation");
        }
        return copy(
                BiVersionStatus.PUBLISHED, validation,
                audit.publishedBy(actorId, now),
                versionNo);
    }

    public BiDimensionVersion archive(Long actorId, Instant now) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only PUBLISHED Dimension can be archived");
        }
        requireMonotonic(now);
        return copy(
                BiVersionStatus.ARCHIVED, validation,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public String recalculateContentDigest() {
        return contentDigest(
                datasetId, datasetVersionId, sourceColumn, valueType, semanticType,
                timeGranularities, analysisTimeZone, temporalSemantics,
                allowedFilterOperators, nullLabel, displayFormat, defaultSort);
    }

    private BiDimensionVersion copy(
            BiVersionStatus newStatus,
            BiValidationResult newValidation,
            BiVersionAudit newAudit,
            long newVersionNo
    ) {
        return new BiDimensionVersion(
                versionId, appId, dimensionId, revisionNo, newStatus,
                datasetId, datasetVersionId, sourceColumn, valueType, semanticType,
                timeGranularities, analysisTimeZone, temporalSemantics,
                allowedFilterOperators, nullLabel, displayFormat, defaultSort,
                contentDigest, newValidation, newAudit, newVersionNo);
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
            throw new IllegalStateException("Dimension version must be DRAFT");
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
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) {
        return BiContentDigest.sha256(
                "bi-dimension-definition-v2", BiIanaZoneCatalog.VERSION,
                BiIanaZoneCatalog.EXPECTED_SHA256,
                datasetId, datasetVersionId,
                sourceColumn, valueType, semanticType,
                canonical(timeGranularities, TimeGranularity.class, "timeGranularities"),
                analysisTimeZone, temporalSemantics,
                canonical(allowedFilterOperators, DimensionFilterOperator.class,
                        "allowedFilterOperators"),
                nullLabel, displayFormat, defaultSort);
    }

    private static void requireTimeSemantics(
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> granularities,
            String zone
    ) {
        if (semanticType == DimensionSemanticType.TIME) {
            if (valueType != DimensionValueType.DATE && valueType != DimensionValueType.DATETIME) {
                throw new IllegalArgumentException("TIME requires DATE or DATETIME");
            }
            if (granularities.isEmpty()) {
                throw new IllegalArgumentException("TIME requires at least one granularity");
            }
        } else if (!granularities.isEmpty()) {
            throw new IllegalArgumentException("non-TIME dimension must not declare granularities");
        }
        if (valueType == DimensionValueType.DATETIME
                && semanticType == DimensionSemanticType.TIME) {
            BiAnalysisTimeZone.requireIanaZone(zone);
        } else if (zone != null) {
            throw new IllegalArgumentException(
                    "analysisTimeZone is only valid for DATETIME TIME dimensions");
        }
    }

    private static void requireFilters(
            DimensionValueType valueType,
            List<DimensionFilterOperator> operators
    ) {
        if (operators.isEmpty()) {
            throw new IllegalArgumentException("allowedFilterOperators must not be empty");
        }
        Set<DimensionFilterOperator> allowed = switch (valueType) {
            case STRING, BOOLEAN -> SIMPLE_FILTERS;
            case DATE, DATETIME, INTEGER, DECIMAL -> ORDERED_FILTERS;
        };
        if (!allowed.containsAll(operators)) {
            throw new IllegalArgumentException("filter operator is incompatible with valueType");
        }
    }

    private static <E extends Enum<E>> List<E> canonical(
            List<E> values,
            Class<E> type,
            String field
    ) {
        List<E> required = List.copyOf(Objects.requireNonNull(values, field));
        if (required.stream().anyMatch(Objects::isNull)
                || Set.copyOf(required).size() != required.size()) {
            throw new IllegalArgumentException(field + " must be duplicate-free");
        }
        return required.stream().sorted(Comparator.comparingInt(Enum::ordinal)).toList();
    }

    private static String boundedTrimmed(
            String value,
            int max,
            String field,
            boolean nullable
    ) {
        if (value == null) {
            if (nullable) {
                return null;
            }
            throw new NullPointerException(field);
        }
        if (value.isBlank() || !value.equals(value.trim()) || value.length() > max) {
            throw new IllegalArgumentException(field + " is invalid");
        }
        return value;
    }
}
