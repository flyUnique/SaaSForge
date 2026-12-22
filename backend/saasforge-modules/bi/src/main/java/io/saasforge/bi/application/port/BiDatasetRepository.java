package io.saasforge.bi.application.port;

import io.saasforge.bi.application.release.BiPortableContent;

import io.saasforge.bi.application.common.BiRepositoryTransactionRequiredException;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BiDatasetRepository {
    /** Reads the already selected exact native versions; current parent admission stays with the caller. */
    default List<BiDatasetVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        return versionIds.stream().distinct().map(id -> findPinnedAggregate(appId, id)).flatMap(Optional::stream).toList();
    }

    /** Exact App/parent history, excluding installation-only SEALED staging. */
    List<BiDatasetVersion> pageVersions(Long appId, Long resourceId, int offset, int limit);

    long countVersions(Long appId, Long resourceId);


    boolean publishNative(BiDatasetVersion published, BiDataset target, Long priorPublishedVersionId, long expectedResourceVersionNo);
    boolean insertPinned(BiDatasetVersion version, long expectedParentVersionNo);
    boolean withdrawNative(BiDatasetVersion withdrawn, long expectedVersionNo);

    boolean restoreNative(BiDataset restored, BiDatasetVersion archivedCurrent,
            BiDatasetVersion restoredPrevious, long expectedResourceVersionNo);

    Optional<BiDataset> find(Long appId, Long datasetId);

    /**
     * Locks the App-scoped stable Dataset row until the caller's active transaction completes.
     *
     * @throws BiRepositoryTransactionRequiredException when no real non-autocommit transaction
     *         is active
     */
    Optional<BiDataset> lock(Long appId, Long datasetId);

    Optional<BiDataset> findByCode(Long appId, String datasetCode);

    long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus);

    List<BiDataset> list(
            Long appId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    );

    Optional<BiDatasetVersion> findCurrentPublishedAggregate(Long appId, Long datasetId);

    Optional<BiDatasetVersion> findDraftAggregate(Long appId, Long datasetId);

    Optional<BiDatasetVersion> lockDraftAggregate(Long appId, Long versionId);

    Optional<BiDatasetVersion> findPinnedAggregate(Long appId, Long versionId);

    Optional<BiDatasetVersion> findVersionByRevision(
            Long appId, Long datasetId, int revisionNo);

    Optional<BiDatasetVersion> findInstalledAggregate(
            Long appId, Long installationId, Long versionId);

    int nextRevisionNo(Long appId, Long datasetId);

    void insert(BiDataset dataset);

    boolean updateDatasetMetadata(
            Long appId,
            Long datasetId,
            String name,
            String description,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );

    boolean updateDatasetEnabled(
            Long appId,
            Long datasetId,
            boolean enabled,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );

    void insertDraftAggregate(BiDatasetVersion draft);

    Optional<BiPortableContent.Dataset> findInstalledDatasetContent(Long appId, Long installationId, Long versionId);

    void insertSealed(
            BiDatasetVersion sealed,
            BiPortableContent.Dataset content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long actorId,
            Instant sealedAt
    );


    java.util.Optional<BiDatasetVersion> findPreparedVersion(Long appId,Long resourceId,io.saasforge.metadata.installation.NativeInstallationReference installation);
    boolean replaceDraftAggregate(BiDatasetVersion draft, long expectedVersionNo);

    boolean saveValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );

    boolean discardDraft(Long appId, Long versionId, long expectedVersionNo);

    boolean publish(
            Long appId,
            Long datasetId,
            BiDatasetVersion published,
            Long priorPublishedVersionId,
            long expectedResourceVersionNo
    );
}
