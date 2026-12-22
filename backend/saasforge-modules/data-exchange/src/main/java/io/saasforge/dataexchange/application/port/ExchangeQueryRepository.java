package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.application.query.ExchangeQueryPageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;

import java.time.Instant;
import java.util.List;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import java.util.Optional;

public interface ExchangeQueryRepository {
    Optional<ExchangeQueryVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo);
    Optional<ExchangeQuery> findOwnedByCode(NativeMetadataOwner owner, String resourceCode);

    /** Exact owner history: null ownerTenantId means this App's PLATFORM rows only. */
    java.util.List<ExchangeQueryVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit);

    long countExactVersions(Long appId, Long ownerTenantId, Long resourceId);

    Optional<ExchangeQueryVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId);


    int MAX_PUBLISHED_CATALOG_CANDIDATES = 201;

    void saveQuery(Long appId, ExchangeQuery query);

    void createVersion(Long appId, ExchangeQueryVersion version);

    void createPublishedCodeVersion(Long appId, ExchangeQueryVersion version);

    boolean updateDraft(Long appId, ExchangeQueryVersion version, String expectedContentDigest);

    boolean transitionVersion(
            Long appId,
            ExchangeQueryVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    );

    boolean tightenExecutionPolicy(Long appId, ExchangeQueryVersion version, String expectedArchiveReason);

    Optional<ExchangeQuery> findForManagement(Long appId, Long tenantId, Long queryId);

    Optional<ExchangeQuery> findAppShared(Long appId, Long queryId);

    Optional<ExchangeQuery> lockPlatform(Long appId, Long queryId);

    boolean lockExecutionVersion(Long appId, Long tenantId, Long queryVersionId);

    String openVersionsDigest(Long appId, Long queryId);

    boolean restoreSuperseded(Long appId, ExchangeQueryVersion version);

    List<ExchangeQuery> listPlatformPublishedForTenant(Long appId, Long tenantId, int limit);

    Optional<ExchangeQueryVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId);

    Optional<Long> findLatestOpenVersionIdForManagement(Long appId, Long tenantId, Long queryId);

    Optional<ExchangeQuery> findAppSharedByCode(Long appId, String queryCode);

    Optional<ExchangeQueryVersion> findAppSharedVersion(Long appId, Long versionId);

    Optional<ExchangeQueryVersion> findAppSharedVersionByRevision(
            Long appId, Long queryId, int revisionNo
    );

    Optional<ExchangeQueryVersion> findVersionByDigest(Long appId, Long queryId, String contentDigest);

    int nextVersionNo(Long appId, Long queryId);

    boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long queryId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long queryId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    );

    boolean updateEnabled(Long appId, Long tenantId, Long queryId, boolean enabled, Instant updatedAt);

    boolean updateAppSharedEnabled(Long appId, Long queryId, boolean enabled, Instant updatedAt);

    Optional<ExchangeQuery> findVisibleByCode(Long appId, Long tenantId, String queryCode);

    Optional<ExchangeQueryVersion> findVersion(Long appId, Long tenantId, Long versionId);

    ExchangeQueryPage page(ExchangeQueryPageQuery query);

}
