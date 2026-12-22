package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePageQuery;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceTenantGrant;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import java.util.Objects;
import java.util.Optional;
import java.time.Instant;

public final class MybatisExchangeDataSourceRepository implements ExchangeDataSourceRepository {
    private final NativeMetadataContentCache contentCache;

    @Override
    public Optional<ExchangeDataSourceVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        if (revisionNo < 1) throw new IllegalArgumentException("revisionNo must be positive");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactRevision(appId, ownerTenantId, resourceId, revisionNo), () -> versionMapper.selectExactRevisionDescriptor(appId, ownerTenantId, resourceId, revisionNo))).map(converter::toDomain);
    }

    @Override
    public boolean restoreSuperseded(Long appId, ExchangeDataSourceVersion version) {
        ExchangeRepositoryArguments.requireAppId(appId);
        Objects.requireNonNull(version);
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_RESTORATION_TRANSACTION_REQUIRED");
        if (version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE
                || version.status() != ExchangeVersionStatus.PUBLISHED || version.archiveReason() != null || !version.pinnedExecutionAllowed())
            throw new IllegalArgumentException("DATA_SOURCE_NATIVE_RESTORE_UNAVAILABLE");
        return versionMapper.restoreSuperseded(appId, version.dataSourceId(), version.versionId(), version.contentDigest()) == 1;
    }

    @Override
    public Optional<ExchangeDataSource> findOwnedByCode(NativeMetadataOwner owner, String resourceCode) {
        ExchangeRepositoryArguments.requireOwner(owner);
        ExchangeRepositoryArguments.requireCode(resourceCode, "resourceCode");
        return Optional.ofNullable(dataSourceMapper.selectOwnedByCode(owner.appId(), owner.tenantId(), resourceCode)).map(converter::toDomain);
    }

    @Override
    public java.util.List<ExchangeDataSourceVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit) {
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
    public Optional<ExchangeDataSourceVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        ExchangeRepositoryArguments.requirePositive(versionId, "versionId");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactHistoryVersion(appId, ownerTenantId, resourceId, versionId), () -> versionMapper.selectExactHistoryVersionDescriptor(appId, ownerTenantId, resourceId, versionId))).map(converter::toDomain);
    }

    private static void requireHistoryArguments(Long appId, Long ownerTenantId, Long resourceId) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeRepositoryArguments.optionalPositive(ownerTenantId, "ownerTenantId");
        ExchangeRepositoryArguments.requirePositive(resourceId, "resourceId");
    }


    private final DataSourceMapper dataSourceMapper;
    private final DataSourceVersionMapper versionMapper;
    private final DataSourceTenantGrantMapper grantMapper;
    private final DataSourceEntityConverter converter;

    public MybatisExchangeDataSourceRepository(DataSourceMapper dataSourceMapper, DataSourceVersionMapper versionMapper, DataSourceTenantGrantMapper grantMapper) {
        this(dataSourceMapper, versionMapper, grantMapper, new DataSourceEntityConverter(), null);
    }

    public MybatisExchangeDataSourceRepository(DataSourceMapper dataSourceMapper, DataSourceVersionMapper versionMapper, DataSourceTenantGrantMapper grantMapper, NativeMetadataContentCache contentCache) {
        this(dataSourceMapper, versionMapper, grantMapper, new DataSourceEntityConverter(), contentCache);
    }

    MybatisExchangeDataSourceRepository(DataSourceMapper dataSourceMapper, DataSourceVersionMapper versionMapper, DataSourceTenantGrantMapper grantMapper, DataSourceEntityConverter converter) {
        this(dataSourceMapper, versionMapper, grantMapper, converter, null);
    }

    private MybatisExchangeDataSourceRepository(DataSourceMapper dataSourceMapper, DataSourceVersionMapper versionMapper, DataSourceTenantGrantMapper grantMapper, DataSourceEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.dataSourceMapper = Objects.requireNonNull(dataSourceMapper, "dataSourceMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.grantMapper = Objects.requireNonNull(grantMapper, "grantMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
    }

    @Override
    public void saveDataSource(Long appId, ExchangeDataSource dataSource) {
        MybatisPlusRepositorySupport.upsertById(
                dataSourceMapper,
                converter.toEntity(
                        ExchangeRepositoryArguments.requireAppId(appId),
                        Objects.requireNonNull(dataSource, "dataSource")
                )
        );
    }

    @Override
    public void createVersion(Long appId, ExchangeDataSourceVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeDataSourceVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireNewDraft(newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.dataSourceId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public void createPublishedCodeVersion(Long appId, ExchangeDataSourceVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeDataSourceVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requirePublishedCodeVersion(newVersion.source(), newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.dataSourceId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public boolean updateDraft(Long appId, ExchangeDataSourceVersion version, String expectedContentDigest) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeDataSourceVersion draft = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireDraftUpdate(draft.status());
        String expectedDigest = ExchangeVersionWriteSupport.requireExpectedDigest(expectedContentDigest);
        return versionMapper.updateDraft(appId, converter.toEntity(draft), expectedDigest) == 1;
    }

    @Override
    public boolean transitionVersion(
            Long appId,
            ExchangeDataSourceVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    ) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeDataSourceVersion target = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireTransition(
                expectedStatus,
                target.status(),
                target.contentDigest(),
                expectedContentDigest
        );
        return versionMapper.transitionVersion(
                appId,
                converter.toEntity(target),
                expectedStatus.name(),
                expectedContentDigest
        ) == 1;
    }

    @Override
    public boolean tightenExecutionPolicy(
            Long appId,
            ExchangeDataSourceVersion version,
            String expectedArchiveReason
    ) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeVersionWriteSupport.requireExecutionPolicyTightening(
                expectedArchiveReason, true,
                version.archiveReason().name(), version.pinnedExecutionAllowed()
        );
        return versionMapper.tightenExecutionPolicy(
                appId,
                converter.toEntity(version),
                expectedArchiveReason
        ) == 1;
    }

    @Override
    public Optional<ExchangeDataSource> findAppSharedByCode(Long appId, String dataSourceCode) {
        return Optional.ofNullable(dataSourceMapper.selectPlatformByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requireCode(dataSourceCode, "dataSourceCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSourceVersion> findAppSharedVersion(Long appId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectPlatformVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ), () -> versionMapper.selectPlatformVersionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSource> findForManagement(Long appId, Long tenantId, Long dataSourceId) {
        return Optional.ofNullable(dataSourceMapper.selectForManagement(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSource> findAppShared(Long appId, Long dataSourceId) {
        return Optional.ofNullable(dataSourceMapper.selectPlatform(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSource> findForAcquisition(Long appId, Long dataSourceId) {
        return Optional.ofNullable(dataSourceMapper.selectForAcquisition(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        )).map(converter::toDomain);
    }

    @Override
    public boolean lockExecutionSource(Long appId, Long tenantId, Long dataSourceId, Long versionId, Long grantId) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId");
        ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId");
        ExchangeRepositoryArguments.requirePositive(versionId, "versionId");
        ExchangeRepositoryArguments.optionalPositive(grantId, "grantId");
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("EXCHANGE_EXECUTION_SOURCE_LOCK_REQUIRES_TRANSACTION");
        }
        return dataSourceMapper.lockExecutionSource(appId, tenantId, dataSourceId, versionId, grantId != null) != null
                && (grantId == null || grantMapper.lockExecutionGrant(appId, tenantId, dataSourceId, grantId) != null);
    }

    @Override
    public boolean hasActiveGrant(Long appId, Long dataSourceId, Long tenantId) {
        return grantMapper.existsActiveGrant(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId")
        );
    }

    @Override
    public Optional<ExchangeDataSourceTenantGrant> findActiveGrant(
            Long appId,
            Long dataSourceId,
            Long tenantId
    ) {
        return Optional.ofNullable(grantMapper.selectActiveGrant(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSourceVersion> findVersionForManagement(
            Long appId,
            Long tenantId,
            Long versionId
    ) {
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
    public Optional<ExchangeDataSourceVersion> findLatestPendingReviewVersion(Long appId, Long dataSourceId) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectLatestPendingReviewVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        ), () -> versionMapper.selectLatestPendingReviewVersionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSourceVersion> findVersionByDigest(
            Long appId,
            Long dataSourceId,
            String contentDigest
    ) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectVersionByDigest(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ), () -> versionMapper.selectVersionByDigestDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSourceVersion> findVersionForAcquisition(
            Long appId,
            Long dataSourceId,
            Long versionId,
            String contentDigest
    ) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectVersionForAcquisition(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ), () -> versionMapper.selectVersionForAcquisitionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ))).map(converter::toDomain);
    }

    @Override
    public int nextVersionNo(Long appId, Long dataSourceId) {
        return versionMapper.selectNextVersionNo(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId")
        );
    }

    @Override
    public boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long dataSourceId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return dataSourceMapper.compareAndSetCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long dataSourceId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return dataSourceMapper.compareAndSetAppSharedCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateEnabled(Long appId, Long tenantId, Long dataSourceId, boolean enabled, Instant updatedAt) {
        return dataSourceMapper.updateEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateAppSharedEnabled(Long appId, Long dataSourceId, boolean enabled, Instant updatedAt) {
        return dataSourceMapper.updateAppSharedEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public void saveGrant(ExchangeDataSourceTenantGrant grant) {
        MybatisPlusRepositorySupport.upsertById(
                grantMapper,
                converter.toEntity(Objects.requireNonNull(grant, "grant"))
        );
    }

    @Override
    public boolean deleteGrant(Long appId, Long dataSourceId, Long tenantId) {
        return grantMapper.deleteGrant(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId"),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId")
        ) == 1;
    }

    @Override
    public Optional<ExchangeDataSource> findVisibleByCode(Long appId, Long tenantId, String dataSourceCode) {
        return Optional.ofNullable(dataSourceMapper.selectVisibleByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requireCode(dataSourceCode, "dataSourceCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeDataSourceVersion> findVersion(Long appId, Long tenantId, Long versionId) {
        DataSourceVersionEntity visibleVersion = read(appId, () -> versionMapper.selectVisibleVersion(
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
    public ExchangeDataSourcePage page(ExchangeDataSourcePageQuery query) {
        Objects.requireNonNull(query, "query");
        var items = dataSourceMapper.selectVisiblePage(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled(),
                query.offset(),
                query.pageSize(),
                query.includePlatformForManagement()
        ).stream().map(converter::toDomain).toList();
        long total = dataSourceMapper.countVisible(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled(),
                query.includePlatformForManagement()
        );
        return new ExchangeDataSourcePage(items, total, query.pageNo(), query.pageSize());
    }

    private void assertParentBelongsToApp(Long appId, Long dataSourceId) {
        Long scopedDataSourceId = ExchangeRepositoryArguments.requirePositive(dataSourceId, "dataSourceId");
        if (!dataSourceMapper.existsByApp(appId, scopedDataSourceId)) {
            throw new IllegalStateException("data source does not belong to app");
        }
    }

    private void insertVersion(Long appId, DataSourceVersionEntity version) {
        if (versionMapper.insert(version) != 1) {
            throw new IllegalStateException("data source version insert failed for app " + appId);
        }
    }
    private DataSourceVersionEntity read(Long appId, java.util.function.Supplier<DataSourceVersionEntity> direct,
            java.util.function.Supplier<DataSourceVersionEntity> descriptor) {
        if (contentCache == null) return direct.get();
        return contentCache.read(ExchangeNativeMetadataDefinitions.EXCHANGE_DATA_SOURCE,
                CacheDataScope.app(ExchangeRepositoryArguments.requireAppId(appId)), direct, descriptor, versionMapper::selectExactBodies);
    }
}
