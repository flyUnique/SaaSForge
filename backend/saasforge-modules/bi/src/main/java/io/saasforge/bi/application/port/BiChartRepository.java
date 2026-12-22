package io.saasforge.bi.application.port;

import io.saasforge.bi.application.common.BiRepositoryTransactionRequiredException;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BiChartRepository {
    /** Reads the already selected exact native versions; current parent admission stays with the caller. */
    default List<BiChartVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        return versionIds.stream().distinct().map(id -> findPinnedAggregate(appId, id)).flatMap(Optional::stream).toList();
    }

    Optional<BiChartVersion> findVersionByRevision(Long appId, Long chartId, int revisionNo);
    int nextRevisionNo(Long appId, Long chartId);
    Optional<BiChartVersion> findPreparedVersion(Long appId, Long chartId,
            io.saasforge.metadata.installation.NativeInstallationReference installation);
    Optional<BiChartVersion> findInstalledAggregate(Long appId, Long installationId, Long versionId);
    Optional<io.saasforge.bi.application.release.BiPortableContent.Chart> findInstalledContent(Long appId, Long installationId, Long versionId);
    void insertSealedAggregate(BiChartVersion version, io.saasforge.bi.application.release.BiPortableContent.Chart content,
            io.saasforge.metadata.installation.NativeInstallationReference installation, Long actorId, Instant sealedAt);
    boolean publishNative(BiChartVersion version,BiChart target,Long previousVersionId,long expectedParentVersionNo);
    boolean insertPinned(BiChartVersion version,long expectedParentVersionNo);
    boolean restoreNative(BiChart target,BiChartVersion archivedCurrent,BiChartVersion restoredPrevious,long expectedParentVersionNo);
    boolean withdrawNative(BiChartVersion withdrawn,long expectedVersionNo);
    /** Exact App/parent history, excluding installation-only SEALED staging. */
    List<BiChartVersion> pageVersions(Long appId, Long resourceId, int offset, int limit);

    long countVersions(Long appId, Long resourceId);


    Optional<BiChart> find(Long appId, Long chartId);

    /**
     * Locks the App-scoped stable Chart until the active transaction completes.
     *
     * @throws BiRepositoryTransactionRequiredException when no real transaction is active
     */
    Optional<BiChart> lock(Long appId, Long chartId);

    Optional<BiChart> findByCode(Long appId, String chartCode);

    long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus);

    List<BiChart> list(
            Long appId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    );

    Optional<BiChartVersion> findCurrentPublishedAggregate(Long appId, Long chartId);

    Optional<BiChartVersion> findDraftAggregate(Long appId, Long chartId);

    Optional<BiChartVersion> lockDraftAggregate(Long appId, Long versionId);

    Optional<BiChartVersion> findPinnedAggregate(Long appId, Long versionId);

    void insert(BiChart chart);

    boolean updateChartMetadata(
            Long appId, Long chartId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    boolean updateChartEnabled(
            Long appId, Long chartId, boolean enabled,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    void insertDraftAggregate(BiChartVersion draft);

    boolean replaceDraftAggregate(BiChartVersion draft, long expectedVersionNo);

    boolean saveValidation(
            Long appId, Long versionId, BiValidationResult validation,
            Long actorId,
            Instant updatedAt, long expectedVersionNo
    );

    boolean discardDraft(Long appId, Long versionId, long expectedVersionNo);

    boolean publish(
            Long appId,
            Long chartId,
            BiChartVersion published,
            Long priorPublishedVersionId,
            long expectedResourceVersionNo
    );
}
