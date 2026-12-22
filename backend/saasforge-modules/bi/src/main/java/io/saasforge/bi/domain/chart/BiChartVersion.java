package io.saasforge.bi.domain.chart;

import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record BiChartVersion(
        Long versionId,
        Long appId,
        Long chartId,
        int revisionNo,
        BiVersionStatus status,
        Long datasetVersionId,
        BiChartType chartType,
        List<BiChartDimensionBinding> dimensionBindings,
        List<BiChartMetricBinding> metricBindings,
        BiChartSort sort,
        Integer topN,
        BiChartStyle style,
        String contentDigest,
        BiValidationResult validation,
        BiVersionAudit audit,
        long versionNo
) {

    private static final String DIGEST_TAG = "bi-chart-definition-v1";

    public BiChartVersion {
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(chartId, "chartId");
        BiContractSupport.requirePositive(revisionNo, "revisionNo");
        Objects.requireNonNull(status, "status");
        BiContractSupport.requirePositive(datasetVersionId, "datasetVersionId");
        Objects.requireNonNull(chartType, "chartType");
        dimensionBindings = List.copyOf(Objects.requireNonNull(
                dimensionBindings, "dimensionBindings"));
        metricBindings = List.copyOf(Objects.requireNonNull(metricBindings, "metricBindings"));
        requireDimensionBindings(dimensionBindings);
        requireMetricBindings(metricBindings);
        if (topN != null && (topN <= 0 || topN > 1_000)) {
            throw new IllegalArgumentException("topN must be between 1 and 1000");
        }
        Objects.requireNonNull(style, "style");
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        BiContractSupport.requireValidation(contentDigest, validation, status);
        Objects.requireNonNull(audit, "audit").validateFor(status, validation);
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static BiChartVersion draft(
            Long versionId,
            Long appId,
            Long chartId,
            int revisionNo,
            Long datasetVersionId,
            BiChartType chartType,
            List<BiChartDimensionBinding> dimensionBindings,
            List<BiChartMetricBinding> metricBindings,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style,
            Long actorId,
            Instant now
    ) {
        String digest = contentDigest(
                datasetVersionId, chartType, dimensionBindings, metricBindings,
                sort, topN, style);
        return new BiChartVersion(
                versionId, appId, chartId, revisionNo, BiVersionStatus.DRAFT,
                datasetVersionId, chartType, dimensionBindings, metricBindings,
                sort, topN, style, digest, null,
                BiVersionAudit.created(actorId, now), 0L);
    }

    public BiChartVersion cloneDraft(
            Long newVersionId,
            int newRevisionNo,
            Long actorId,
            Instant now
    ) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only current PUBLISHED Chart can be cloned");
        }
        return draft(
                newVersionId, appId, chartId, newRevisionNo, datasetVersionId,
                chartType, dimensionBindings, metricBindings, sort, topN, style, actorId, now);
    }

    public BiChartVersion seal(BiValidationResult result, Long actorId, Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (!result.valid() || !contentDigest.equals(result.validatedDigest()) || now.isBefore(result.validatedAt())
                || !audit.createdBy().equals(actorId)) throw new IllegalArgumentException("invalid Chart installation seal");
        return copy(BiVersionStatus.SEALED,result,audit.maintainedBy(actorId, now),versionNo);
    }

    public BiChartVersion restorePublished(Long actorId, Instant now) {
        if (status!=BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Chart can be restored");
        requireMonotonic(now);
        return copy(BiVersionStatus.PUBLISHED,validation,audit.maintainedBy(actorId, now),versionNo+1);
    }

    public BiChartVersion withdraw(Long actorId, Instant now) {
        if (status!=BiVersionStatus.ARCHIVED) throw new IllegalStateException("only ARCHIVED Chart can be withdrawn");
        requireMonotonic(now);
        return copy(BiVersionStatus.WITHDRAWN,validation,audit.maintainedBy(actorId, now),versionNo+1);
    }

    public BiChartVersion edit(
            Long newDatasetVersionId,
            BiChartType newChartType,
            List<BiChartDimensionBinding> newDimensionBindings,
            List<BiChartMetricBinding> newMetricBindings,
            BiChartSort newSort,
            Integer newTopN,
            BiChartStyle newStyle,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        BiContractSupport.requirePositive(actorId, "actorId");
        requireMonotonic(now);
        BiChartVersion edited = draft(
                versionId, appId, chartId, revisionNo, newDatasetVersionId,
                newChartType, newDimensionBindings, newMetricBindings,
                newSort, newTopN, newStyle, audit.createdBy(), audit.createdAt());
        return new BiChartVersion(
                edited.versionId, edited.appId, edited.chartId, edited.revisionNo,
                edited.status, edited.datasetVersionId, edited.chartType,
                edited.dimensionBindings, edited.metricBindings, edited.sort,
                edited.topN, edited.style, edited.contentDigest, null,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public BiChartVersion withValidation(BiValidationResult result, Long actorId, Instant updatedAt) {
        requireDraft();
        Objects.requireNonNull(result, "result");
        requireMonotonic(updatedAt);
        if (updatedAt.isBefore(result.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        if (!contentDigest.equals(result.validatedDigest())) {
            throw new IllegalArgumentException("validatedDigest must match contentDigest");
        }
        return copy(
                status, result,
                audit.maintainedBy(actorId, updatedAt),
                versionNo + 1L);
    }

    public BiChartVersion publish(Long actorId, Instant now) {
        requireDraft();
        requireMonotonic(now);
        if (validation == null || !validation.valid()
                || !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalStateException("Chart publication requires successful validation");
        }
        return copy(
                BiVersionStatus.PUBLISHED, validation,
                audit.publishedBy(actorId, now),
                versionNo);
    }

    public BiChartVersion archive(Long actorId, Instant now) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only PUBLISHED Chart can be archived");
        }
        requireMonotonic(now);
        return copy(
                BiVersionStatus.ARCHIVED, validation,
                audit.maintainedBy(actorId, now),
                versionNo + 1L);
    }

    public String recalculateContentDigest() {
        return contentDigest(
                datasetVersionId, chartType, dimensionBindings, metricBindings,
                sort, topN, style);
    }

    private BiChartVersion copy(
            BiVersionStatus newStatus,
            BiValidationResult newValidation,
            BiVersionAudit newAudit,
            long newVersionNo
    ) {
        return new BiChartVersion(
                versionId, appId, chartId, revisionNo, newStatus, datasetVersionId,
                chartType, dimensionBindings, metricBindings, sort, topN, style,
                contentDigest, newValidation, newAudit, newVersionNo);
    }

    private void requireDraft() {
        if (status != BiVersionStatus.DRAFT) {
            throw new IllegalStateException("Chart version must be DRAFT");
        }
    }

    private void requireMonotonic(Instant now) {
        Objects.requireNonNull(now, "updatedAt");
        if (now.isBefore(audit.updatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede prior updatedAt");
        }
    }

    private static String contentDigest(
            Long datasetVersionId,
            BiChartType chartType,
            List<BiChartDimensionBinding> dimensions,
            List<BiChartMetricBinding> metrics,
            BiChartSort sort,
            Integer topN,
            BiChartStyle style
    ) {
        return BiContentDigest.sha256(
                DIGEST_TAG, datasetVersionId, chartType,
                List.copyOf(Objects.requireNonNull(dimensions, "dimensionBindings")),
                List.copyOf(Objects.requireNonNull(metrics, "metricBindings")),
                sort, topN, Objects.requireNonNull(style, "style"));
    }

    private static void requireDimensionBindings(List<BiChartDimensionBinding> values) {
        Set<String> targets = new HashSet<>();
        for (int index = 0; index < values.size(); index++) {
            BiChartDimensionBinding value = Objects.requireNonNull(values.get(index),
                    "dimension binding");
            if (value.orderNo() != index) {
                throw new IllegalArgumentException(
                        "dimensionBindings orderNo must match list index");
            }
            if (!targets.add(value.dimensionVersionId() + ":" + value.role().name())) {
                throw new IllegalArgumentException(
                        "dimension version/role bindings must be unique");
            }
        }
    }

    private static void requireMetricBindings(List<BiChartMetricBinding> values) {
        Set<String> targets = new HashSet<>();
        for (int index = 0; index < values.size(); index++) {
            BiChartMetricBinding value = Objects.requireNonNull(values.get(index),
                    "metric binding");
            if (value.orderNo() != index) {
                throw new IllegalArgumentException(
                        "metricBindings orderNo must match list index");
            }
            if (!targets.add(value.metricVersionId() + ":" + value.role().name())) {
                throw new IllegalArgumentException(
                        "metric version/role bindings must be unique");
            }
        }
    }
}
