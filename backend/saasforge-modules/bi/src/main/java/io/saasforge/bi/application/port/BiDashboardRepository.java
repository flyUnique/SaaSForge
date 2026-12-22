package io.saasforge.bi.application.port;

import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface BiDashboardRepository {
    /** Reads the already selected exact native versions; current parent admission stays with the caller. */
    default List<BiDashboardVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        return versionIds.stream().distinct().map(id -> findPinnedAggregate(appId, id)).flatMap(Optional::stream).toList();
    }

    Optional<BiDashboardVersion> findVersionByRevision(Long appId, Long dashboardId, int revisionNo);
    int nextRevisionNo(Long appId,Long dashboardId);
    Optional<BiDashboardVersion> findPreparedVersion(Long appId,Long dashboardId,
            io.saasforge.metadata.installation.NativeInstallationReference installation);
    Optional<BiDashboardVersion> findInstalledAggregate(Long appId,Long installationId,Long versionId);
    Optional<io.saasforge.bi.application.release.BiPortableContent.Dashboard> findInstalledContent(Long appId,Long installationId,Long versionId);
    void insertSealedAggregate(BiDashboardVersion version,io.saasforge.bi.application.release.BiPortableContent.Dashboard content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,Long actorId,Instant sealedAt);
    void lockAppDefaults(Long appId);
    Optional<BiDashboard> findDefault(Long appId);
    boolean publishNative(BiDashboardVersion version,BiDashboard target,Long previousVersionId,long expectedParentVersionNo);
    boolean insertPinned(BiDashboardVersion version,long expectedParentVersionNo);
    boolean restoreNative(BiDashboard target,BiDashboardVersion archivedCurrent,BiDashboardVersion restoredPrevious,long expectedParentVersionNo);
    boolean withdrawNative(BiDashboardVersion withdrawn,long expectedVersionNo);
    /** Exact App/parent history, excluding installation-only SEALED staging. */
    List<BiDashboardVersion> pageVersions(Long appId, Long resourceId, int offset, int limit);

    long countVersions(Long appId, Long resourceId);


    Optional<BiDashboard> find(Long appId, Long dashboardId);

    Optional<BiDashboard> lock(Long appId, Long dashboardId);

    Optional<BiDashboard> findByCode(Long appId, String dashboardCode);

    long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus);

    List<BiDashboard> list(
            Long appId,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    );

    long countVisiblePublished(Long appId);

    List<BiDashboard> listVisiblePublished(Long appId, int offset, int limit);

    Optional<BiDashboardVersion> findCurrentPublishedAggregate(Long appId, Long dashboardId);

    Optional<BiDashboardVersion> findDraftAggregate(Long appId, Long dashboardId);

    Optional<BiDashboardVersion> lockDraftAggregate(Long appId, Long versionId);

    Optional<BiDashboardVersion> findPinnedAggregate(Long appId, Long versionId);

    void insert(BiDashboard dashboard);

    boolean updateDashboardMetadata(
            Long appId, Long dashboardId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    boolean updateDashboardEnabled(
            Long appId, Long dashboardId, boolean enabled,
            Long actorId, Instant updatedAt, long expectedVersionNo
    );

    void insertDraftAggregate(BiDashboardVersion draft);

    boolean replaceDraftAggregate(BiDashboardVersion draft, long expectedVersionNo);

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
            Long dashboardId,
            BiDashboardVersion published,
            Long priorPublishedVersionId,
            long expectedResourceVersionNo
    );

    boolean updateNavigation(
            Long appId,
            Long dashboardId,
            boolean isDefault,
            int displayOrder,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    );
}
