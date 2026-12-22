package io.saasforge.dataexchange.adapter.persistence.mybatis;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.common.persistence.mybatis.MybatisPlusRepositorySupport;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePage;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePageQuery;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import io.saasforge.metadata.installation.NativeMetadataOwner;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import java.util.Objects;
import java.util.Optional;
import java.time.Instant;

public final class MybatisExchangeTemplateRepository implements ExchangeTemplateRepository {
    private final NativeMetadataContentCache contentCache;

    @Override
    public Optional<NativeMetadataOwner> findVersionOwner(Long appId, Long versionId) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeRepositoryArguments.requirePositive(versionId, "versionId");
        return Optional.ofNullable(templateMapper.selectVersionOwner(appId, versionId))
                .map(converter::toDomain)
                .map(template -> new NativeMetadataOwner(template.scope().name().equals("APP") ? MetadataScope.APP : MetadataScope.TENANT, appId, template.tenantId()));
    }

    @Override
    public Optional<ExchangeTemplateVersion> findExactRevision(Long appId, Long ownerTenantId, Long resourceId, int revisionNo) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        if (revisionNo < 1) throw new IllegalArgumentException("revisionNo must be positive");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactRevision(appId, ownerTenantId, resourceId, revisionNo), () -> versionMapper.selectExactRevisionDescriptor(appId, ownerTenantId, resourceId, revisionNo))).map(converter::toDomain);
    }

    @Override
    public boolean restoreSuperseded(Long appId, ExchangeTemplateVersion version,
            io.saasforge.dataexchange.domain.common.ExchangeVersionSupersession qualification) {
        ExchangeRepositoryArguments.requireAppId(appId);
        Objects.requireNonNull(version);
        Objects.requireNonNull(qualification);
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_RESTORATION_TRANSACTION_REQUIRED");
        if (version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.ONLINE
                || version.status() != ExchangeVersionStatus.PUBLISHED || !version.templateId().equals(qualification.resourceId())
                || !version.versionId().equals(qualification.previousVersionId()))
            throw new IllegalArgumentException("TEMPLATE_NATIVE_RESTORE_UNAVAILABLE");
        return versionMapper.restoreSuperseded(appId, version.versionId(), version.contentDigest(), qualification) == 1;
    }

    @Override
    public Optional<ExchangeTemplate> findOwnedByCode(NativeMetadataOwner owner, String resourceCode) {
        ExchangeRepositoryArguments.requireOwner(owner);
        ExchangeRepositoryArguments.requireCode(resourceCode, "resourceCode");
        return Optional.ofNullable(templateMapper.selectOwnedByCode(owner.appId(), owner.tenantId(), resourceCode)).map(converter::toDomain);
    }

    @Override
    public java.util.List<ExchangeTemplateVersion> pageExactVersions(Long appId, Long ownerTenantId, Long resourceId, int offset, int limit) {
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
    public Optional<ExchangeTemplateVersion> findExactVersion(Long appId, Long ownerTenantId, Long resourceId, Long versionId) {
        requireHistoryArguments(appId, ownerTenantId, resourceId);
        ExchangeRepositoryArguments.requirePositive(versionId, "versionId");
        return Optional.ofNullable(read(appId, () -> versionMapper.selectExactHistoryVersion(appId, ownerTenantId, resourceId, versionId), () -> versionMapper.selectExactHistoryVersionDescriptor(appId, ownerTenantId, resourceId, versionId))).map(converter::toDomain);
    }

    private static void requireHistoryArguments(Long appId, Long ownerTenantId, Long resourceId) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeRepositoryArguments.optionalPositive(ownerTenantId, "ownerTenantId");
        ExchangeRepositoryArguments.requirePositive(resourceId, "resourceId");
    }


    private final TemplateMapper templateMapper;
    private final TemplateVersionMapper versionMapper;
    private final TemplateEntityConverter converter;

    public MybatisExchangeTemplateRepository(TemplateMapper templateMapper, TemplateVersionMapper versionMapper) {
        this(templateMapper, versionMapper, new TemplateEntityConverter(), null);
    }

    public MybatisExchangeTemplateRepository(TemplateMapper templateMapper, TemplateVersionMapper versionMapper, NativeMetadataContentCache contentCache) {
        this(templateMapper, versionMapper, new TemplateEntityConverter(), contentCache);
    }

    MybatisExchangeTemplateRepository(TemplateMapper templateMapper, TemplateVersionMapper versionMapper, TemplateEntityConverter converter) {
        this(templateMapper, versionMapper, converter, null);
    }

    private MybatisExchangeTemplateRepository(TemplateMapper templateMapper, TemplateVersionMapper versionMapper, TemplateEntityConverter converter, NativeMetadataContentCache contentCache) {
        this.contentCache = contentCache;
        this.templateMapper = Objects.requireNonNull(templateMapper, "templateMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
    }

    @Override
    public void saveTemplate(Long appId, ExchangeTemplate template) {
        MybatisPlusRepositorySupport.upsertById(
                templateMapper,
                converter.toEntity(
                        ExchangeRepositoryArguments.requireAppId(appId),
                        Objects.requireNonNull(template, "template")
                )
        );
    }

    @Override
    public void createVersion(Long appId, ExchangeTemplateVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeTemplateVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireNewDraft(newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.templateId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public void createPublishedCodeVersion(Long appId, ExchangeTemplateVersion version) {
        Long scopedAppId = ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeTemplateVersion newVersion = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requirePublishedCodeVersion(newVersion.source(), newVersion.status());
        assertParentBelongsToApp(scopedAppId, newVersion.templateId());
        insertVersion(scopedAppId, converter.toEntity(newVersion));
    }

    @Override
    public boolean updateDraft(Long appId, ExchangeTemplateVersion version, String expectedContentDigest) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeTemplateVersion draft = Objects.requireNonNull(version, "version");
        ExchangeVersionWriteSupport.requireDraftUpdate(draft.status());
        String expectedDigest = ExchangeVersionWriteSupport.requireExpectedDigest(expectedContentDigest);
        return versionMapper.updateDraft(appId, converter.toEntity(draft), expectedDigest) == 1;
    }

    @Override
    public boolean transitionVersion(
            Long appId,
            ExchangeTemplateVersion version,
            ExchangeVersionStatus expectedStatus,
            String expectedContentDigest
    ) {
        ExchangeRepositoryArguments.requireAppId(appId);
        ExchangeTemplateVersion target = Objects.requireNonNull(version, "version");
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
    public Optional<ExchangeTemplate> findForManagement(Long appId, Long tenantId, Long templateId) {
        return Optional.ofNullable(templateMapper.selectForManagement(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeTemplate> findAppShared(Long appId, Long templateId) {
        return Optional.ofNullable(templateMapper.selectPlatform(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeTemplateVersion> findVersionForManagement(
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
    public Optional<ExchangeTemplate> findAppSharedByCode(Long appId, String templateCode) {
        return Optional.ofNullable(templateMapper.selectPlatformByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requireCode(templateCode, "templateCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeTemplateVersion> findAppSharedVersion(Long appId, Long versionId) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectPlatformVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ), () -> versionMapper.selectPlatformVersionDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(versionId, "versionId")
        ))).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeTemplateVersion> findVersionByDigest(
            Long appId,
            Long templateId,
            String contentDigest
    ) {
        return Optional.ofNullable(read(appId, () -> versionMapper.selectVersionByDigest(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ), () -> versionMapper.selectVersionByDigestDescriptor(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                ExchangeVersionWriteSupport.requireExpectedDigest(contentDigest)
        ))).map(converter::toDomain);
    }

    @Override
    public int nextVersionNo(Long appId, Long templateId) {
        return versionMapper.selectNextVersionNo(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId")
        );
    }

    @Override
    public boolean compareAndSetCurrentPublishedVersion(
            Long appId,
            Long tenantId,
            Long templateId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return templateMapper.compareAndSetCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean compareAndSetAppSharedCurrentPublishedVersion(
            Long appId,
            Long templateId,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return templateMapper.compareAndSetAppSharedCurrentPublishedVersion(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                ExchangeRepositoryArguments.optionalPositive(expectedVersionId, "expectedVersionId"),
                ExchangeRepositoryArguments.optionalPositive(newVersionId, "newVersionId"),
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateEnabled(Long appId, Long tenantId, Long templateId, boolean enabled, Instant updatedAt) {
        return templateMapper.updateEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public boolean updateAppSharedEnabled(Long appId, Long templateId, boolean enabled, Instant updatedAt) {
        return templateMapper.updateAppSharedEnabled(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(templateId, "templateId"),
                enabled,
                Objects.requireNonNull(updatedAt, "updatedAt")
        ) == 1;
    }

    @Override
    public Optional<ExchangeTemplate> findVisibleByCode(Long appId, Long tenantId, String templateCode) {
        return Optional.ofNullable(templateMapper.selectVisibleByCode(
                ExchangeRepositoryArguments.requireAppId(appId),
                ExchangeRepositoryArguments.requirePositive(tenantId, "tenantId"),
                ExchangeRepositoryArguments.requireCode(templateCode, "templateCode")
        )).map(converter::toDomain);
    }

    @Override
    public Optional<ExchangeTemplateVersion> findVersion(Long appId, Long tenantId, Long versionId) {
        TemplateVersionEntity visibleVersion = read(appId, () -> versionMapper.selectVisibleVersion(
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
    public ExchangeTemplatePage page(ExchangeTemplatePageQuery query) {
        Objects.requireNonNull(query, "query");
        var items = templateMapper.selectVisiblePage(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled(),
                query.offset(),
                query.pageSize()
        ).stream().map(converter::toDomain).toList();
        long total = templateMapper.countVisible(
                ExchangeRepositoryArguments.requireAppId(query.appId()),
                query.tenantId(),
                query.keyword(),
                query.enabled()
        );
        return new ExchangeTemplatePage(items, total, query.pageNo(), query.pageSize());
    }

    private void assertParentBelongsToApp(Long appId, Long templateId) {
        Long scopedTemplateId = ExchangeRepositoryArguments.requirePositive(templateId, "templateId");
        if (!templateMapper.existsByApp(appId, scopedTemplateId)) {
            throw new IllegalStateException("template does not belong to app");
        }
    }

    private void insertVersion(Long appId, TemplateVersionEntity version) {
        if (versionMapper.insert(version) != 1) {
            throw new IllegalStateException("template version insert failed for app " + appId);
        }
    }
    private TemplateVersionEntity read(Long appId, java.util.function.Supplier<TemplateVersionEntity> direct,
            java.util.function.Supplier<TemplateVersionEntity> descriptor) {
        if (contentCache == null) return direct.get();
        return contentCache.read(ExchangeNativeMetadataDefinitions.EXCHANGE_TEMPLATE,
                CacheDataScope.app(ExchangeRepositoryArguments.requireAppId(appId)), direct, descriptor, versionMapper::selectExactBodies);
    }
}
