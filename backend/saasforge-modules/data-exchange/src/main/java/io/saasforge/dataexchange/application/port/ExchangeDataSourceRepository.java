package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Optional;
import java.time.Instant;

public interface ExchangeDataSourceRepository {
    Optional<ExchangeDataSourceVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo);
    boolean restoreSuperseded(Long appId, ExchangeDataSourceVersion version);

    Optional<ExchangeDataSource> findOwnedByCode(NativeMetadataOwner owner, String resourceCode);

    /** Exact owner history: null ownerTenantId means this App's PLATFORM rows only. */
    java.util.List<ExchangeDataSourceVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit);

    long countExactVersions(Long appId, Long ownerTenantId, Long resourceId);

    Optional<ExchangeDataSourceVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId);


    void saveDataSource(Long appId, ExchangeDataSource dataSource);

    void createVersion(Long appId, ExchangeDataSourceVersion version);

    void createPublishedCodeVersion(Long appId, ExchangeDataSourceVersion version);

    boolean updateDraft(Long appId, ExchangeDataSourceVersion version, String expectedContentDigest);

    boolean transitionVersion(
            Long appId,
            ExchangeDataSourceVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    );

    boolean tightenExecutionPolicy(
            Long appId,
            ExchangeDataSourceVersion version,
            String expectedArchiveReason
    );

    Optional<ExchangeDataSource> findForManagement(Long appId, Long tenantId, Long dataSourceId);

    Optional<ExchangeDataSource> findAppShared(Long appId, Long dataSourceId);

    Optional<ExchangeDataSource> findForAcquisition(Long appId, Long dataSourceId);

    /** Locks the exact ordinary execution source/version, plus the accepted tenant grant for APP sources. */
    boolean lockExecutionSource(Long appId, Long tenantId, Long dataSourceId, Long versionId, Long grantId);

    boolean hasActiveGrant(Long appId, Long dataSourceId, Long tenantId);

    Optional<ExchangeDataSourceTenantGrant> findActiveGrant(
            Long appId,
            Long dataSourceId,
            Long tenantId
    );

    Optional<ExchangeDataSourceVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId);

    Optional<ExchangeDataSourceVersion> findLatestPendingReviewVersion(Long appId, Long dataSourceId);

    Optional<ExchangeDataSourceVersion> findVersionByDigest(
            Long appId,
            Long dataSourceId,
            String contentDigest
    );

    Optional<ExchangeDataSourceVersion> findVersionForAcquisition(
            Long appId,
            Long dataSourceId,
            Long versionId,
            String contentDigest
    );

    int nextVersionNo(Long appId, Long dataSourceId);

    boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long dataSourceId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long dataSourceId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean updateEnabled(Long appId, Long tenantId, Long dataSourceId, boolean enabled, Instant updatedAt);

    boolean updateAppSharedEnabled(Long appId, Long dataSourceId, boolean enabled, Instant updatedAt);

    Optional<ExchangeDataSource> findAppSharedByCode(Long appId, String dataSourceCode);

    Optional<ExchangeDataSourceVersion> findAppSharedVersion(Long appId, Long versionId);

    void saveGrant(ExchangeDataSourceTenantGrant grant);

    boolean deleteGrant(Long appId, Long dataSourceId, Long tenantId);

    Optional<ExchangeDataSource> findVisibleByCode(Long appId, Long tenantId, String dataSourceCode);

    Optional<ExchangeDataSourceVersion> findVersion(Long appId, Long tenantId, Long versionId);

    ExchangeDataSourcePage page(ExchangeDataSourcePageQuery query);
}
