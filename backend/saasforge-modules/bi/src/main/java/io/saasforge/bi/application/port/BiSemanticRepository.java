package io.saasforge.bi.application.port;

import io.saasforge.bi.application.release.BiPortableContent;

import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BiSemanticRepository {
    /** Reads the already selected exact native versions; current parent admission stays with the caller. */
    default List<BiMetricVersion> findPinnedMetrics(Long appId, List<Long> versionIds) {
        return versionIds.stream().distinct().map(id -> findPinnedMetric(appId, id)).flatMap(Optional::stream).toList();
    }

    /** Reads the already selected exact native versions; current parent admission stays with the caller. */
    default List<BiDimensionVersion> findPinnedDimensions(Long appId, List<Long> versionIds) {
        return versionIds.stream().distinct().map(id -> findPinnedDimension(appId, id)).flatMap(Optional::stream).toList();
    }

    Optional<BiDimensionVersion> findDimensionVersionByRevision(Long appId, Long dimensionId, int revisionNo);
    /** Exact App/parent history, excluding installation-only SEALED staging. */
    List<BiMetricVersion> pageMetricVersions(Long appId, Long resourceId, int offset, int limit);

    long countMetricVersions(Long appId, Long resourceId);

    /** Exact App/parent history, excluding installation-only SEALED staging. */
    List<BiDimensionVersion> pageDimensionVersions(Long appId, Long resourceId, int offset, int limit);

    long countDimensionVersions(Long appId, Long resourceId);


    boolean publishNativeMetric(BiMetricVersion published, BiMetric target, Long priorPublishedVersionId, long expectedResourceVersionNo);
    boolean insertPinnedMetric(BiMetricVersion version, long expectedParentVersionNo);
    boolean withdrawNativeMetric(BiMetricVersion withdrawn, long expectedVersionNo);

    boolean restoreNativeMetric(BiMetric restored, BiMetricVersion archivedCurrent,
            BiMetricVersion restoredPrevious, long expectedResourceVersionNo);

    boolean publishNativeDimension(BiDimensionVersion version, BiDimension target, Long previousVersionId, long expectedVersionNo);
    boolean insertPinnedDimension(BiDimensionVersion version, long expectedParentVersionNo);
    boolean restoreNativeDimension(BiDimension target, BiDimensionVersion archivedCurrent,
            BiDimensionVersion restoredPrevious, long expectedParentVersionNo);
    boolean withdrawNativeDimension(BiDimensionVersion withdrawn, long expectedVersionNo);

    Optional<BiDimension> findDimensionByCode(Long appId, Long datasetId, String dimensionCode);
    int nextDimensionRevisionNo(Long appId, Long dimensionId);
    Optional<BiDimensionVersion> findPreparedDimensionVersion(Long appId, Long dimensionId,
            io.saasforge.metadata.installation.NativeInstallationReference installation);
    Optional<BiDimensionVersion> findInstalledDimension(Long appId, Long installationId, Long versionId);
    Optional<BiPortableContent.Dimension> findInstalledDimensionContent(Long appId, Long installationId, Long versionId);
    void insertSealedDimension(BiDimensionVersion version, BiPortableContent.Dimension content,
            io.saasforge.metadata.installation.NativeInstallationReference installation, Long actorId, Instant now);

    Optional<BiDimension> findDimension(Long appId, Long dimensionId);

    Optional<BiMetric> findMetric(Long appId, Long metricId);

    Optional<BiMetric> findMetricByCode(Long appId, Long datasetId, String metricCode);

    /** Lock all matching parents in ascending ID order in the caller's transaction. */
    List<BiDimension> lockDimensions(Long appId, List<Long> dimensionIds);

    /** Always lock dimensions before metrics and acquire metrics in ascending ID order. */
    List<BiMetric> lockMetrics(Long appId, List<Long> metricIds);

    Optional<BiDimension> lockDimension(Long appId, Long dimensionId);

    Optional<BiMetric> lockMetric(Long appId, Long metricId);

    long countDimensions(
            Long appId,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus
    );

    List<BiDimension> listDimensions(
            Long appId,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    );

    long countMetrics(
            Long appId,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus
    );

    List<BiMetric> listMetrics(
            Long appId,
            Long datasetId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    );

    Optional<BiDimensionVersion> findCurrentPublishedDimension(Long appId, Long dimensionId);

    Optional<BiMetricVersion> findCurrentPublishedMetric(Long appId, Long metricId);

    Optional<BiDimensionVersion> findDimensionDraftAggregate(Long appId, Long dimensionId);

    Optional<BiMetricVersion> findMetricDraftAggregate(Long appId, Long metricId);

    Optional<BiDimensionVersion> lockDimensionDraftAggregate(Long appId, Long versionId);

    Optional<BiMetricVersion> lockMetricDraftAggregate(Long appId, Long versionId);

    Optional<BiDimensionVersion> findPinnedDimension(Long appId, Long versionId);

    Optional<BiMetricVersion> findPinnedMetric(Long appId, Long versionId);

    Optional<BiMetricVersion> findMetricVersionByRevision(
            Long appId, Long metricId, int revisionNo);

    Optional<BiMetricVersion> findInstalledMetric(
            Long appId, Long installationId, Long versionId);

    int nextMetricRevisionNo(Long appId, Long metricId);

    void insertDimension(BiDimension dimension);

    void insertMetric(BiMetric metric);

    boolean updateDimensionMetadata(
            Long appId, Long dimensionId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    boolean updateMetricMetadata(
            Long appId, Long metricId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    boolean updateDimensionEnabled(
            Long appId, Long dimensionId, boolean enabled,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    boolean updateMetricEnabled(
            Long appId, Long metricId, boolean enabled,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    void insertDimensionDraft(BiDimensionVersion draft);

    void insertMetricDraft(BiMetricVersion draft);

    Optional<BiPortableContent.Metric> findInstalledMetricContent(Long appId, Long installationId, Long versionId);

    void insertSealedMetric(
            BiMetricVersion sealed,
            BiPortableContent.Metric content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long actorId,
            Instant sealedAt
    );


    java.util.Optional<BiMetricVersion> findPreparedMetricVersion(Long appId,Long resourceId,io.saasforge.metadata.installation.NativeInstallationReference installation);
    boolean replaceDimensionDraft(BiDimensionVersion draft, long expectedVersionNo);

    boolean replaceMetricDraft(BiMetricVersion draft, long expectedVersionNo);

    boolean saveDimensionValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );

    boolean saveMetricValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );

    boolean discardDimensionDraft(Long appId, Long versionId, long expectedVersionNo);

    boolean discardMetricDraft(Long appId, Long versionId, long expectedVersionNo);

    boolean publishDimension(
            Long appId,
            Long dimensionId,
            BiDimensionVersion published,
            Long priorPublishedVersionId,
            long expectedResourceVersionNo
    );

    boolean publishMetric(
            Long appId,
            Long metricId,
            BiMetricVersion published,
            Long priorPublishedVersionId,
            long expectedResourceVersionNo
    );
}
