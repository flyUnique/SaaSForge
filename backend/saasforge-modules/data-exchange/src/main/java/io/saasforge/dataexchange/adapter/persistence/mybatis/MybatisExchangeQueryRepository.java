package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.application.query.ExchangeQueryPageQuery;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;

import java.time.Instant;
import java.util.List;
import io.saasforge.metadata.installation.NativeMetadataOwner;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import java.util.Objects;
import java.util.Optional;

public final class MybatisExchangeQueryRepository implements ExchangeQueryRepository {
    private final NativeMetadataContentCache contentCache;

    @Override
    public Optional<ExchangeQueryVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        if (revisionNo < 1) throw new IllegalArgumentException("revisionNo must be positive");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactRevision(appId, ownerTenantId, resourceId, revisionNo), () -> versionMapper.selectExactRevisionDescriptor(appId, ownerTenantId, resourceId, revisionNo))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQuery> findOwnedByCode(NativeMetadataOwner owner, String resourceCode) {
        ExchangeRepositoryArguments.requireOwner(owner);
        ExchangeRepositoryArguments.requireCode(resourceCode, "resourceCode");
        return Optional.ofNullable(queryMapper.selectOwnedByCode(owner.appId(), owner.tenantId(), resourceCode)).map(converter::toDomain);
    }

    @Override
    public java.util.List<ExchangeQueryVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return versionMapper.selectExactHistory(appId, ownerTenantId, resourceId, offset, limit).stream().map(converter::toDomain).toList();
    }

    @Override
    public long countExactVersions(Long appId, Long ownerTenantId, Long resourceId) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        return versionMapper.countExactHistory(appId, ownerTenantId, resourceId);
    }

    @Override
    public Optional<ExchangeQueryVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        ExchangeRepositoryArguments.requirePositive(versionId, "versionId");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactHistoryVersion(appId, ownerTenantId, resourceId, versionId), () -> versionMapper.selectExactHistoryVersionDescriptor(appId, ownerTenantId, resourceId, versionId))).map(converter::toDomain);
    }

    private static void requireHistoryArguments(Long appId, Long ownerTenantId, Long resourceId) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeRepositoryArguments.optionalPositive(ownerTenantId, "ownerTenantId");
        ExchangeRepositoryArguments.requirePositive(resourceId, "resourceId");
    }


    private final QueryMapper queryMapper;
    private final QueryVersionMapper versionMapper;
    private final QueryEntityConverter converter;

    public MybatisExchangeQueryRepository(QueryMapper queryMapper, QueryVersionMapper versionMapper) {
        this(queryMapper, versionMapper, new QueryEntityConverter(), null);
    }

    public MybatisExchangeQueryRepository(QueryMapper queryMapper, QueryVersionMapper versionMapper, NativeMetadataContentCache contentCache) {
        this(queryMapper, versionMapper, new QueryEntityConverter(), contentCache);
    }

    MybatisExchangeQueryRepository(QueryMapper queryMapper, QueryVersionMapper versionMapper, QueryEntityConverter converter) {
        this(queryMapper, versionMapper, converter, null);
    }

    private MybatisExchangeQueryRepository(QueryMapper queryMapper, QueryVersionMapper versionMapper, QueryEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.queryMapper = Objects.requireNonNull(queryMapper, "queryMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
    }

    @Override
    public void saveQuery(Long appId, ExchangeQuery query) {
        MybatisPlusRepositorySupport.upsertById(
                queryMapper,
                converter.toEntity(
                        ExchangeRepositoryArguments.requireAppId(appId),
                        Objects.requireNonNull(query, "query")
                )
        );
    }

    @Override
    public void createVersion(Long appId, ExchangeQueryVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeQueryVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireNewDraft(newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.queryId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public void createPublishedCodeVersion(Long appId, ExchangeQueryVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeQueryVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requirePublishedCodeVersion(newVersion.source(), newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.queryId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public boolean updateDraft(Long appId, ExchangeQueryVersion version, String expectedContentDigest) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeQueryVersion draft = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireDraftUpdate(draft.status());
        String expectedDigest = ExchangeVersionWriteSupport.requireExpectedDigest(expectedContentDigest);
        if (!lockParent(appId, draft.queryId())) {
            return false;
        }
        return versionMapper.updateDraft(appId, converter.toEntity(draft), expectedDigest) == 1;
    }

    @Override
    public boolean transitionVersion(
            Long appId,
            ExchangeQueryVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    ) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeQueryVersion target = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireTransition(
                expectedStatus,
                target.status(),
                target.contentDigest(),
                expectedContentDigest
        );
        if (!lockParent(appId, target.queryId())) {
            return false;
        }
        return versionMapper.transitionVersion(
                appId,
                converter.toEntity(target),
                expectedStatus.name(),
                expectedContentDigest
        ) == 1;
    }

    @Override
    public boolean tightenExecutionPolicy(Long appId, ExchangeQueryVersion version, String expectedArchiveReason) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeVersionWriteSupport.requireExecutionPolicyTightening(
                expectedArchiveReason, true,
                version.archiveReason().name(), version.pinnedExecutionAllowed()
        );
        if (!lockParent(appId, version.queryId())) {
            return false;
        }
        return versionMapper.tightenExecutionPolicy(appId, converter.toEntity(version), expectedArchiveReason) == 1;
    }

    @Override
    public Optional<ExchangeQuery> findForManagement(Long appId, Long tenantId, Long queryId) {
        return Optional.ofNullable(queryMapper.selectForManagement(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQuery> findAppShared(Long appId, Long queryId) {
        return Optional.ofNullable(queryMapper.selectPlatform(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQuery> lockPlatform(Long appId, Long queryId) {
        return Optional.ofNullable(queryMapper.lockPlatform(ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"))).map(converter::toDomain);
    }

    @Override
    public boolean lockExecutionVersion(Long appId, Long tenantId, Long queryVersionId) {
        Long queryId = queryMapper.lockExecutionParent(appId, tenantId, queryVersionId);
        return queryId != null && queryMapper.lockExecutionVersion(appId, queryId, queryVersionId) != null;
    }

    @Override
    public String openVersionsDigest(Long appId, Long queryId) {
        return io.saasforge.dataexchange.domain.common.ExchangeContentDigest.sha256(queryMapper.openVersionsState(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId")));
    }

    @Override
    public boolean restoreSuperseded(Long appId, ExchangeQueryVersion version) {
        ExchangeRepositoryArguments.requireAppId(appId);
        if (version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE
                || version.status() != ExchangeVersionStatus.PUBLISHED || version.archiveReason() != null) {
            throw new IllegalArgumentException("restoration requires a native published version");
        }
        return versionMapper.restoreSuperseded(appId, version.versionId(), version.queryId(), version.contentDigest()) == 1;
    }

    @Override
    public List<ExchangeQuery> listPlatformPublishedForTenant(Long appId, Long tenantId, int limit) {
        if (limit <= 0 || limit > MAX_PUBLISHED_CATALOG_CANDIDATES) {
            throw new IllegalArgumentException("published catalog candidate limit is invalid");
        }
        return queryMapper.selectPlatformPublishedForTenant(
                        ExchangeRepositoryArguments.requireAppId(appId),
                        ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                        limit
                )
                .stream()
                .map(converter::toDomain)
                .toList();
    }

    @Override
    public Optional<ExchangeQueryVersion> findVersionForManagement(Long appId, Long tenantId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectVersionForManagement(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ), () -> versionMapper.selectVersionForManagementDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<Long> findLatestOpenVersionIdForManagement(Long appId, Long tenantId, Long queryId) {
        return Optional.ofNullable(versionMapper.selectLatestOpenVersionIdForManagement(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId")
        ));
    }

    @Override
    public Optional<ExchangeQuery> findAppSharedByCode(Long appId, String queryCode) {
        return Optional.ofNullable(queryMapper.selectPlatformByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requireCode(queryCode, "queryCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQueryVersion> findAppSharedVersion(Long appId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectPlatformVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ), () -> versionMapper.selectPlatformVersionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQueryVersion> findAppSharedVersionByRevision(
            Long appId, Long queryId, int revisionNo
    ) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        QueryVersionEntity entity = read(appId, () -> versionMapper.selectPlatformVersionByRevision(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                revisionNo), () -> versionMapper.selectPlatformVersionByRevisionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                revisionNo));
        return Optional.ofNullable(entity).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQueryVersion> findVersionByDigest(Long appId, Long queryId, String contentDigest) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectVersionByDigest(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ), () -> versionMapper.selectVersionByDigestDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ))).map(converter::toDomain);
    }

    @Override
    public int nextVersionNo(Long appId, Long queryId) {
        return versionMapper.selectNextVersionNo(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId")
        );
    }

    @Override
    public boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long queryId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return queryMapper.compareAndSetCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long queryId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return queryMapper.compareAndSetAppSharedCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateEnabled(Long appId, Long tenantId, Long queryId, boolean enabled, Instant updatedAt) {
        return queryMapper.updateEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateAppSharedEnabled(Long appId, Long queryId, boolean enabled, Instant updatedAt) {
        return queryMapper.updateAppSharedEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(queryId, "queryId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public Optional<ExchangeQuery> findVisibleByCode(Long appId, Long tenantId, String queryCode) {
        return Optional.ofNullable(queryMapper.selectVisibleByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requireCode(queryCode, "queryCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeQueryVersion> findVersion(Long appId, Long tenantId, Long versionId) {
        QueryVersionEntity visibleVersion = read(appId, () -> versionMapper.selectVisibleVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ), () -> versionMapper.selectVisibleVersionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ));
        return Optional.ofNullable(visibleVersion).map(converter::toDomain);
    }

    @Override
    public ExchangeQueryPage page(ExchangeQueryPageQuery query) {
        Objects.requireNonNull(query, "query");
        var items = queryMapper.selectVisiblePage(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled(),
                query.includeUnpublished(),
                query.offset(),
                query.pageSize()
        ).stream().map(converter::toDomain).toList();
        long total = queryMapper.countVisible(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled(),
                query.includeUnpublished()
        );
        return new ExchangeQueryPage(items, total, query.pageNo(), query.pageSize());
    }

    private void assertParentBelongsToApp(Long appId, Long queryId) {
        Long scopedQueryId = ExchangeRepositoryArguments.requirePositive(queryId, "queryId");
        if (!queryMapper.existsByApp(appId, scopedQueryId)) {
            throw new IllegalStateException("query does not belong to app");
        }
    }

    private boolean lockParent(Long appId, Long queryId) {
        return queryMapper.lockParent(appId, queryId) != null;
    }

    private void insertVersion(Long appId, QueryVersionEntity version) {
        if (!lockParent(appId, version.getQueryId())) {
            throw new IllegalStateException("Query parent unavailable in App");
        }
        if (versionMapper.insert(version) != 1) {
            throw new IllegalStateException("query version insert failed for app " + appId);
        }
    }

    private QueryVersionEntity read(Long appId, java.util.function.Supplier<QueryVersionEntity> direct,
            java.util.function.Supplier<QueryVersionEntity> descriptor) {
        if (contentCache == null) return direct.get();
        return contentCache.read(ExchangeNativeMetadataDefinitions.EXCHANGE_QUERY_VERSION,
                CacheDataScope.app(ExchangeRepositoryArguments.requireAppId(appId)), direct, descriptor, versionMapper::selectExactBodies);
    }
}
