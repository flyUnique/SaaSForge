package io.saasforge.bi.adapter.persistence.mybatis.dataset;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

import io.saasforge.bi.application.release.BiPortableContent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryArguments;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryTransactionGuard;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.bi.domain.version.BiValidationResult;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.bi.adapter.persistence.mybatis.BiNativeMetadataDefinitions;
import java.util.Objects;
import java.util.Optional;

public final class MybatisBiDatasetRepository implements BiDatasetRepository {
    @Override
    public List<BiDatasetVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        Long app = appId(appId);
        var ids = Objects.requireNonNull(versionIds, "versionIds").stream().map(value -> id(value, "versionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        java.util.function.Supplier<List<BiDatasetVersionEntity>> direct = () -> BiLiveMapper.list(versionMapper, new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BiDatasetVersionEntity>().eq("app_id", appId(appId)).in("id", ids));
        var rows = contentCache == null ? direct.get() : contentCache.readAll(BiNativeMetadataDefinitions.BI_DATASET_VERSION,
                CacheDataScope.app(app), direct, () -> versionMapper.selectDescriptors(app, ids), versionMapper::selectExactBodies);
        return rows.stream().map(converter::toDomain).toList();
    }

    @Override
    public List<BiDatasetVersion> pageVersions(Long appId, Long resourceId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        return BiLiveMapper.list(versionMapper, new QueryWrapper<BiDatasetVersionEntity>()
                .eq("app_id", appId(appId)).eq("dataset_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED").orderByDesc("revision_no", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> converter.toDomain(row)).toList();
    }

    @Override
    public long countVersions(Long appId, Long resourceId) {
        return versionMapper.selectCount(new QueryWrapper<BiDatasetVersionEntity>()
                .eq("app_id", appId(appId)).eq("dataset_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED"));
    }


    private static final String JSONB_HANDLER =
            "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler";

    private final BiDatasetMapper datasetMapper;
    private final BiDatasetVersionMapper versionMapper;
    private final BiDatasetEntityConverter converter;
    private final BiRepositoryTransactionGuard transactionGuard;
    private final NativeMetadataContentCache contentCache;

    public MybatisBiDatasetRepository(
            BiDatasetMapper datasetMapper,
            BiDatasetVersionMapper versionMapper,
            BiDatasetEntityConverter converter,
            DataSource dataSource
    ) {
        this(datasetMapper, versionMapper, converter, dataSource, null);
    }

    public MybatisBiDatasetRepository(
            BiDatasetMapper datasetMapper,
            BiDatasetVersionMapper versionMapper,
            BiDatasetEntityConverter converter,
            DataSource dataSource,
            NativeMetadataContentCache contentCache
    ) {
        this.contentCache = contentCache;
        this.datasetMapper = Objects.requireNonNull(datasetMapper, "datasetMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.transactionGuard = new BiRepositoryTransactionGuard(dataSource);
    }

    @Override
    public boolean publishNative(BiDatasetVersion published, BiDataset target, Long priorPublishedVersionId, long expectedResourceVersionNo) {
        transactionGuard.requireActive();
        if (published.status() != BiVersionStatus.PUBLISHED) throw new IllegalArgumentException("native version must be PUBLISHED");
        if (!published.appId().equals(target.appId()) || !published.datasetId().equals(target.id())
                || !published.versionId().equals(target.currentPublishedVersionId())
                || !published.audit().publishedBy().equals(target.updatedBy())
                || !published.audit().updatedAt().equals(target.updatedAt())) {
            throw new IllegalArgumentException("invalid installed parent state");
        }
        var stable = lock(published.appId(), published.datasetId()).orElse(null);
        if (stable == null || stable.versionNo() != expectedResourceVersionNo
                || !Objects.equals(stable.currentPublishedVersionId(), priorPublishedVersionId)
                || stable.updatedAt().isAfter(published.audit().updatedAt())) return false;
        if (target.versionNo() != expectedResourceVersionNo + 1) throw new IllegalArgumentException("invalid installed parent revision");
        if (versionMapper.insert(converter.toEntity(published)) != 1) throw new BiRepositoryConflictException("Dataset", published.datasetId(), "insert native version");
        if (!switchNativeHead(target, priorPublishedVersionId, expectedResourceVersionNo)) {
            throw new BiRepositoryConflictException("Dataset", published.datasetId(), "switch native head");
        }
        if (priorPublishedVersionId != null && versionMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDatasetVersionEntity>()
                        .set("status", "ARCHIVED").set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt()).setSql("version_no = version_no + 1")
                        .eq("app_id", published.appId()).eq("dataset_id", published.datasetId())
                        .eq("id", priorPublishedVersionId).eq("status", "PUBLISHED")) != 1) {
            throw new BiRepositoryConflictException("Dataset", published.datasetId(), "archive native predecessor");
        }
        return true;
    }

    @Override
    public boolean restoreNative(BiDataset restored, BiDatasetVersion archivedCurrent,
            BiDatasetVersion restoredPrevious, long expectedResourceVersionNo) {
        transactionGuard.requireActive();
        if (restored.versionNo() != expectedResourceVersionNo + 1
                || !Objects.equals(restored.currentPublishedVersionId(), restoredPrevious == null ? null : restoredPrevious.versionId())) {
            throw new IllegalArgumentException("invalid native restoration head");
        }
        if (!switchNativeHead(restored, archivedCurrent == null ? null : archivedCurrent.versionId(), expectedResourceVersionNo)) return false;
        boolean sameVersion = archivedCurrent != null && restoredPrevious != null
                && archivedCurrent.versionId().equals(restoredPrevious.versionId());
        if (!sameVersion) {
            if (archivedCurrent != null) restoreNativeStatus(restored, archivedCurrent, BiVersionStatus.PUBLISHED, BiVersionStatus.ARCHIVED);
            if (restoredPrevious != null) restoreNativeStatus(restored, restoredPrevious, BiVersionStatus.ARCHIVED, BiVersionStatus.PUBLISHED);
        }
        return true;
    }

    @Override
    public boolean insertPinned(BiDatasetVersion version, long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status() != BiVersionStatus.ARCHIVED) throw new IllegalArgumentException("pinned Dataset must be ARCHIVED");
        var parent = lock(version.appId(), version.datasetId()).orElse(null);
        if (parent == null || parent.versionNo() != expectedParentVersionNo || parent.updatedAt().isAfter(version.audit().updatedAt())) return false;
        if (versionMapper.insert(converter.toEntity(version)) != 1) {
            throw new BiRepositoryConflictException("Dataset", version.datasetId(), "insert exact pinned version");
        }
        return true;
    }

    @Override
    public boolean withdrawNative(BiDatasetVersion withdrawn, long expectedVersionNo) {
        transactionGuard.requireActive();
        if (withdrawn.status() != BiVersionStatus.WITHDRAWN || withdrawn.versionNo() != expectedVersionNo + 1) {
            throw new IllegalArgumentException("invalid Dataset withdrawal version");
        }
        var parent = lock(withdrawn.appId(), withdrawn.datasetId()).orElse(null);
        if (parent == null || withdrawn.versionId().equals(parent.currentPublishedVersionId())) return false;
        return versionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDatasetVersionEntity>()
                .set("status", "WITHDRAWN").set("updated_by_type", withdrawn.audit().updatedByType().name()).set("updated_by", withdrawn.audit().updatedBy()).set("updated_at", withdrawn.audit().updatedAt()).set("version_no", withdrawn.versionNo())
                .eq("app_id", withdrawn.appId()).eq("dataset_id", parent.id()).eq("id", withdrawn.versionId())
                .eq("status", "ARCHIVED").eq("content_digest", withdrawn.contentDigest()).eq("version_no", expectedVersionNo)) == 1;
    }

    private void restoreNativeStatus(BiDataset parent, BiDatasetVersion version, BiVersionStatus expected, BiVersionStatus target) {
        if (!parent.appId().equals(version.appId()) || !parent.id().equals(version.datasetId()) || version.status() != target) {
            throw new IllegalArgumentException("invalid native version restoration");
        }
        if (versionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDatasetVersionEntity>()
                .set("status", target.name()).set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at", version.audit().updatedAt()).set("version_no", version.versionNo())
                .eq("app_id", parent.appId()).eq("dataset_id", parent.id()).eq("id", version.versionId())
                .eq("status", expected.name()).eq("content_digest", version.contentDigest()).eq("version_no", version.versionNo() - 1)) != 1) {
            throw new BiRepositoryConflictException("Dataset", parent.id(), "restore native version");
        }
    }

    private boolean switchNativeHead(BiDataset target, Long expectedVersion, long expectedResourceVersionNo) {
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDatasetEntity>()
                .set("current_published_version_id", target.currentPublishedVersionId()).set("enabled", target.enabled())
                .set("dataset_name", target.name()).set("description", target.description())
                .set("updated_by", target.updatedBy()).set("updated_at", target.updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id", appId(target.appId())).eq("id", id(target.id(), "resourceId"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedResourceVersionNo)).le("updated_at", target.updatedAt());
        if (expectedVersion == null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id", expectedVersion);
        return datasetMapper.update(null, update) == 1;
    }

    @Override
    public Optional<BiDataset> find(Long appId, Long datasetId) {
        return Optional.ofNullable(BiLiveMapper.one(datasetMapper, Wrappers.lambdaQuery(BiDatasetEntity.class)
                        .eq(BiDatasetEntity::getAppId, appId(appId))
                        .eq(BiDatasetEntity::getId, id(datasetId, "datasetId"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiDataset> lock(Long appId, Long datasetId) {
        transactionGuard.requireActive();
        LambdaQueryWrapper<BiDatasetEntity> query = Wrappers
                .lambdaQuery(BiDatasetEntity.class)
                .eq(BiDatasetEntity::getAppId, appId(appId))
                .eq(BiDatasetEntity::getId, id(datasetId, "datasetId"))
                .last("for update");
        return Optional.ofNullable(BiLiveMapper.one(datasetMapper, query)).map(converter::toDomain);
    }

    @Override
    public Optional<BiDataset> findByCode(Long appId, String datasetCode) {
        return Optional.ofNullable(BiLiveMapper.one(datasetMapper, Wrappers.lambdaQuery(BiDatasetEntity.class)
                        .eq(BiDatasetEntity::getAppId, appId(appId))
                        .eq(BiDatasetEntity::getDatasetCode,
                                BiRepositoryArguments.requireText(datasetCode, "datasetCode"))))
                .map(converter::toDomain);
    }

    @Override
    public long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus) {
        return datasetMapper.selectCount(pageQuery(appId, keyword, enabled, versionStatus));
    }

    @Override
    public List<BiDataset> list(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus,
            int offset, int limit
    ) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiDatasetEntity> query = pageQuery(appId, keyword, enabled, versionStatus);
        query.orderByAsc("dataset_code", "id").last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(datasetMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiDatasetVersion> findCurrentPublishedAggregate(Long appId, Long datasetId) {
        BiDataset stable = find(appId, datasetId).orElse(null);
        if (stable == null || stable.currentPublishedVersionId() == null) {
            return Optional.empty();
        }
        return findVersion(appId, stable.currentPublishedVersionId(), BiVersionStatus.PUBLISHED, false);
    }

    @Override
    public Optional<BiDatasetVersion> findDraftAggregate(Long appId, Long datasetId) {
        LambdaQueryWrapper<BiDatasetVersionEntity> query = Wrappers
                .lambdaQuery(BiDatasetVersionEntity.class)
                .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                .eq(BiDatasetVersionEntity::getDatasetId, id(datasetId, "datasetId"))
                .eq(BiDatasetVersionEntity::getStatus, BiVersionStatus.DRAFT.name());
        return Optional.ofNullable(BiLiveMapper.one(versionMapper, query)).map(converter::toDomain);
    }

    @Override
    public Optional<BiDatasetVersion> lockDraftAggregate(Long appId, Long versionId) {
        return findVersion(appId, versionId, BiVersionStatus.DRAFT, true);
    }

    @Override
    public Optional<BiDatasetVersion> findPinnedAggregate(Long appId, Long versionId) {
        return findVersion(appId, versionId, null, false);
    }

    @Override
    public Optional<BiDatasetVersion> findVersionByRevision(
            Long appId, Long datasetId, int revisionNo
    ) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        return Optional.ofNullable(BiLiveMapper.one(versionMapper, Wrappers
                        .lambdaQuery(BiDatasetVersionEntity.class)
                        .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                        .eq(BiDatasetVersionEntity::getDatasetId,
                                id(datasetId, "datasetId"))
                        .eq(BiDatasetVersionEntity::getRevisionNo, revisionNo)))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiDatasetVersion> findInstalledAggregate(
            Long appId, Long installationId, Long versionId
    ) {
        Long requiredAppId = appId(appId);
        Long requiredInstallationId = id(installationId, "installationId");
        Long requiredVersionId = id(versionId, "versionId");
        if (versionMapper.countSeal(
                requiredAppId, requiredInstallationId, requiredVersionId) != 1L) {
            return Optional.empty();
        }
        return findVersion(requiredAppId, requiredVersionId, BiVersionStatus.SEALED, false);
    }

    @Override
    public int nextRevisionNo(Long appId, Long datasetId) {
        transactionGuard.requireActive();
        return versionMapper.nextRevisionNo(appId(appId), id(datasetId, "datasetId"));
    }

    @Override
    public void insert(BiDataset dataset) {
        datasetMapper.insert(converter.toEntity(Objects.requireNonNull(dataset, "dataset")));
    }

    @Override
    public boolean updateDatasetMetadata(
            Long appId, Long datasetId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        Instant normalizedUpdatedAt = BiRepositoryArguments.requireInstant(
                updatedAt, "updatedAt");
        return datasetMapper.update(null, Wrappers.lambdaUpdate(BiDatasetEntity.class)
                .set(BiDatasetEntity::getDatasetName, BiRepositoryArguments.requireText(name, "name"))
                .set(BiDatasetEntity::getDescription, description)
                .set(BiDatasetEntity::getUpdatedBy, id(actorId, "actorId"))
                .set(BiDatasetEntity::getUpdatedAt, normalizedUpdatedAt)
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetEntity::getAppId, appId(appId))
                .eq(BiDatasetEntity::getId, id(datasetId, "datasetId"))
                .le(BiDatasetEntity::getUpdatedAt, normalizedUpdatedAt)
                .eq(BiDatasetEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean updateDatasetEnabled(
            Long appId, Long datasetId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        Instant normalizedUpdatedAt = BiRepositoryArguments.requireInstant(
                updatedAt, "updatedAt");
        return datasetMapper.update(null, Wrappers.lambdaUpdate(BiDatasetEntity.class)
                .set(BiDatasetEntity::isEnabled, enabled)
                .set(BiDatasetEntity::getUpdatedBy, id(actorId, "actorId"))
                .set(BiDatasetEntity::getUpdatedAt, normalizedUpdatedAt)
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetEntity::getAppId, appId(appId))
                .eq(BiDatasetEntity::getId, id(datasetId, "datasetId"))
                .le(BiDatasetEntity::getUpdatedAt, normalizedUpdatedAt)
                .eq(BiDatasetEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public void insertDraftAggregate(BiDatasetVersion draft) {
        requireDraft(draft);
        versionMapper.insert(converter.toEntity(draft));
    }

    @Override
    public Optional<BiPortableContent.Dataset> findInstalledDatasetContent(Long appId, Long installationId, Long versionId) {
        return Optional.ofNullable(versionMapper.findInstalledContent(appId(appId), id(installationId, "installationId"), id(versionId, "versionId")))
                .map(converter::readInstalledDatasetContent);
    }

    @Override
    public void insertSealed(
            BiDatasetVersion sealed,
            BiPortableContent.Dataset content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long actorId,
            Instant sealedAt
    ) {
        transactionGuard.requireActive();
        requireSealed(sealed);
        Long requiredActorId = id(actorId, "actorId");
        Instant requiredSealedAt = BiRepositoryArguments.requireInstant(sealedAt, "sealedAt");
        versionMapper.insert(converter.toEntity(sealed));
        versionMapper.insertSeal(
                sealed.appId(), installation.installationId(), sealed.datasetId(),
                sealed.versionId(), requiredActorId, requiredSealedAt,installation.planRevision(),installation.materialDigest(),converter.writeInstalledDatasetContent(content));
    }

    @Override
    public Optional<BiDatasetVersion> findPreparedVersion(Long appId,Long resourceId,io.saasforge.metadata.installation.NativeInstallationReference installation) {
        Objects.requireNonNull(installation,"installation");
        Long versionId = versionMapper.findPreparedVersionId(appId(appId),id(resourceId,"resourceId"),
                installation.installationId(),installation.planRevision(),installation.materialDigest());
        return versionId == null ? Optional.empty() : findInstalledAggregate(appId,installation.installationId(),versionId);
    }

    @Override
    public boolean replaceDraftAggregate(BiDatasetVersion draft, long expectedVersionNo) {
        requireDraft(draft);
        BiDatasetVersionEntity entity = converter.toEntity(draft);
        return versionMapper.update(null, Wrappers.lambdaUpdate(BiDatasetVersionEntity.class)
                .set(BiDatasetVersionEntity::getExchangeQueryId, entity.getExchangeQueryId())
                .set(BiDatasetVersionEntity::getExchangeQueryVersionId,
                        entity.getExchangeQueryVersionId())
                .set(BiDatasetVersionEntity::getExchangeQueryDigest, entity.getExchangeQueryDigest())
                .set(BiDatasetVersionEntity::getExchangeDataSourceId,
                        entity.getExchangeDataSourceId())
                .set(BiDatasetVersionEntity::getExchangeDataSourceVersionId,
                        entity.getExchangeDataSourceVersionId())
                .set(BiDatasetVersionEntity::getExchangeDataSourceDigest,
                        entity.getExchangeDataSourceDigest())
                .set(BiDatasetVersionEntity::getParameterSchemaSnapshot,
                        entity.getParameterSchemaSnapshot(), JSONB_HANDLER)
                .set(BiDatasetVersionEntity::getOutputSchemaSnapshot,
                        entity.getOutputSchemaSnapshot(), JSONB_HANDLER)
                .set(BiDatasetVersionEntity::getParameterBindingPayload,
                        entity.getParameterBindingPayload(), JSONB_HANDLER)
                .set(BiDatasetVersionEntity::getDataScopeResourceCode,
                        entity.getDataScopeResourceCode())
                .set(BiDatasetVersionEntity::getDataScopeEnforcement,
                        entity.getDataScopeEnforcement())
                .set(BiDatasetVersionEntity::getQuerySecurityScopeContractDigest,
                        entity.getQuerySecurityScopeContractDigest())
                .set(BiDatasetVersionEntity::getMaxRows, entity.getMaxRows())
                .set(BiDatasetVersionEntity::getQueryTimeoutSeconds,
                        entity.getQueryTimeoutSeconds())
                .set(BiDatasetVersionEntity::getCacheTtlSeconds, entity.getCacheTtlSeconds())
                .set(BiDatasetVersionEntity::getContentDigest, entity.getContentDigest())
                .set(BiDatasetVersionEntity::getValidationStatus, null)
                .set(BiDatasetVersionEntity::getValidatedDigest, null)
                .set(BiDatasetVersionEntity::getValidationSummaryPayload, null)
                .set(BiDatasetVersionEntity::getValidatedAt, null)
                .set(BiDatasetVersionEntity::getUpdatedByType, entity.getUpdatedByType())
                .set(BiDatasetVersionEntity::getUpdatedBy, entity.getUpdatedBy())
                .set(BiDatasetVersionEntity::getUpdatedAt, entity.getUpdatedAt())
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetVersionEntity::getAppId, appId(draft.appId()))
                .eq(BiDatasetVersionEntity::getId, id(draft.versionId(), "versionId"))
                .eq(BiDatasetVersionEntity::getDatasetId, id(draft.datasetId(), "datasetId"))
                .eq(BiDatasetVersionEntity::getStatus, BiVersionStatus.DRAFT.name())
                .le(BiDatasetVersionEntity::getUpdatedAt, entity.getUpdatedAt())
                .eq(BiDatasetVersionEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean saveValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    ) {
        Objects.requireNonNull(validation, "validation");
        Instant normalizedUpdatedAt = BiRepositoryArguments.requireInstant(updatedAt, "updatedAt");
        if (normalizedUpdatedAt.isBefore(validation.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        BiDatasetVersionEntity values = new BiDatasetVersionEntity();
        converter.writeValidation(values, validation);
        return versionMapper.update(null, Wrappers.lambdaUpdate(BiDatasetVersionEntity.class)
                .set(BiDatasetVersionEntity::getValidationStatus, values.getValidationStatus())
                .set(BiDatasetVersionEntity::getValidatedDigest, validation.validatedDigest())
                .set(BiDatasetVersionEntity::getValidationSummaryPayload,
                        values.getValidationSummaryPayload(), JSONB_HANDLER)
                .set(BiDatasetVersionEntity::getValidatedAt, validation.validatedAt())
                .set(BiDatasetVersionEntity::getUpdatedByType, "SYS_USER")
                .set(BiDatasetVersionEntity::getUpdatedBy, id(actorId, "actorId"))
                .set(BiDatasetVersionEntity::getUpdatedAt, normalizedUpdatedAt)
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                .eq(BiDatasetVersionEntity::getId, id(versionId, "versionId"))
                .eq(BiDatasetVersionEntity::getStatus, BiVersionStatus.DRAFT.name())
                .eq(BiDatasetVersionEntity::getContentDigest, validation.validatedDigest())
                .le(BiDatasetVersionEntity::getCreatedAt, validation.validatedAt())
                .le(BiDatasetVersionEntity::getUpdatedAt, normalizedUpdatedAt)
                .eq(BiDatasetVersionEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean discardDraft(Long appId, Long versionId, long expectedVersionNo) {
        return versionMapper.delete(Wrappers.lambdaQuery(BiDatasetVersionEntity.class)
                .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                .eq(BiDatasetVersionEntity::getId, id(versionId, "versionId"))
                .eq(BiDatasetVersionEntity::getStatus, BiVersionStatus.DRAFT.name())
                .eq(BiDatasetVersionEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean publish(
            Long appId, Long datasetId, BiDatasetVersion published,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        transactionGuard.requireActive();
        requirePublished(published, appId, datasetId);
        var stableUpdate = Wrappers.lambdaUpdate(BiDatasetEntity.class)
                .set(BiDatasetEntity::getCurrentPublishedVersionId, published.versionId())
                .set(BiDatasetEntity::getUpdatedBy, published.audit().publishedBy())
                .set(BiDatasetEntity::getUpdatedAt, published.audit().updatedAt())
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetEntity::getAppId, appId(appId))
                .eq(BiDatasetEntity::getId, id(datasetId, "datasetId"))
                .le(BiDatasetEntity::getUpdatedAt, published.audit().updatedAt())
                .eq(BiDatasetEntity::getVersionNo,
                        BiRepositoryArguments.requireVersion(expectedResourceVersionNo));
        if (priorPublishedVersionId == null) {
            stableUpdate.isNull(BiDatasetEntity::getCurrentPublishedVersionId);
        } else {
            stableUpdate.eq(BiDatasetEntity::getCurrentPublishedVersionId, priorPublishedVersionId);
        }
        if (datasetMapper.update(null, stableUpdate) != 1) {
            return false;
        }
        if (versionMapper.update(null, Wrappers.lambdaUpdate(BiDatasetVersionEntity.class)
                .set(BiDatasetVersionEntity::getStatus, BiVersionStatus.PUBLISHED.name())
                .set(BiDatasetVersionEntity::getPublishedBy, published.audit().publishedBy())
                .set(BiDatasetVersionEntity::getPublishedAt, published.audit().publishedAt())
                .set(BiDatasetVersionEntity::getUpdatedByType, published.audit().updatedByType().name())
                .set(BiDatasetVersionEntity::getUpdatedBy, published.audit().updatedBy())
                .set(BiDatasetVersionEntity::getUpdatedAt, published.audit().updatedAt())
                .setSql("version_no = version_no + 1")
                .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                .eq(BiDatasetVersionEntity::getDatasetId, id(datasetId, "datasetId"))
                .eq(BiDatasetVersionEntity::getId, id(published.versionId(), "versionId"))
                .eq(BiDatasetVersionEntity::getStatus, BiVersionStatus.DRAFT.name())
                .eq(BiDatasetVersionEntity::getContentDigest, published.contentDigest())
                .eq(BiDatasetVersionEntity::getValidationStatus, "VALID")
                .eq(BiDatasetVersionEntity::getValidatedDigest, published.contentDigest())
                .le(BiDatasetVersionEntity::getUpdatedAt, published.audit().updatedAt())
                .eq(BiDatasetVersionEntity::getVersionNo, published.versionNo())) != 1) {
            throw new BiRepositoryConflictException(
                    "Dataset", datasetId, "promote validated draft");
        }
        if (priorPublishedVersionId != null && versionMapper.update(null,
                Wrappers.lambdaUpdate(BiDatasetVersionEntity.class)
                        .set(BiDatasetVersionEntity::getStatus, BiVersionStatus.ARCHIVED.name())
                        .set(BiDatasetVersionEntity::getUpdatedByType, published.audit().updatedByType().name())
                .set(BiDatasetVersionEntity::getUpdatedBy, published.audit().updatedBy())
                .set(BiDatasetVersionEntity::getUpdatedAt, published.audit().updatedAt())
                        .setSql("version_no = version_no + 1")
                        .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                        .eq(BiDatasetVersionEntity::getDatasetId, id(datasetId, "datasetId"))
                        .eq(BiDatasetVersionEntity::getId,
                                id(priorPublishedVersionId, "priorPublishedVersionId"))
                        .eq(BiDatasetVersionEntity::getStatus,
                                BiVersionStatus.PUBLISHED.name())
                        .le(BiDatasetVersionEntity::getUpdatedAt,
                                published.audit().updatedAt())
                        .le(BiDatasetVersionEntity::getPublishedAt,
                                published.audit().updatedAt())) != 1) {
            throw new BiRepositoryConflictException(
                    "Dataset", datasetId, "archive prior published version");
        }
        return true;
    }

    private QueryWrapper<BiDatasetEntity> pageQuery(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus
    ) {
        QueryWrapper<BiDatasetEntity> query = Wrappers.query();
        query.eq("app_id", appId(appId));
        String normalized = BiRepositoryArguments.keyword(keyword);
        if (normalized != null) {
            query.and(part -> part.apply("lower(dataset_code) like {0}", "%" + normalized + "%")
                    .or().apply("lower(dataset_name) like {0}", "%" + normalized + "%"));
        }
        if (enabled != null) {
            query.eq("enabled", enabled);
        }
        if (versionStatus != null) {
            query.exists("select 1 from bi_dataset_version v where "
                    + "v.app_id = bi_dataset.app_id and v.dataset_id = bi_dataset.id "
                    + "and v.status = {0}", versionStatus.name());
        }
        return query;
    }

    private Optional<BiDatasetVersion> findVersion(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        LambdaQueryWrapper<BiDatasetVersionEntity> query = Wrappers
                .lambdaQuery(BiDatasetVersionEntity.class)
                .eq(BiDatasetVersionEntity::getAppId, appId(appId))
                .eq(BiDatasetVersionEntity::getId, id(versionId, "versionId"));
        if (status != null) {
            query.eq(BiDatasetVersionEntity::getStatus, status.name());
        }
        if (lock) {
            query.last("for update");
        }
        if (contentCache == null || lock) return Optional.ofNullable(BiLiveMapper.one(versionMapper, query)).map(converter::toDomain);
        return Optional.ofNullable(contentCache.read(BiNativeMetadataDefinitions.BI_DATASET_VERSION, CacheDataScope.app(appId(appId)),
                () -> BiLiveMapper.one(versionMapper, query),
                () -> versionMapper.selectDescriptor(appId(appId), id(versionId, "versionId"), status == null ? null : status.name()),
                versionMapper::selectExactBodies)).map(converter::toDomain);
    }

    private static void requireDraft(BiDatasetVersion draft) {
        Objects.requireNonNull(draft, "draft");
        if (draft.status() != BiVersionStatus.DRAFT) {
            throw new IllegalArgumentException("draft status is required");
        }
    }

    private static void requireSealed(BiDatasetVersion sealed) {
        Objects.requireNonNull(sealed, "sealed");
        if (sealed.status() != BiVersionStatus.SEALED
                || sealed.audit().publishedBy() != null
                || sealed.audit().publishedAt() != null) {
            throw new IllegalArgumentException("sealed status and created-only audit are required");
        }
    }

    private static void requirePublished(
            BiDatasetVersion published, Long appId, Long datasetId
    ) {
        Objects.requireNonNull(published, "published");
        if (published.status() != BiVersionStatus.PUBLISHED
                || !published.appId().equals(appId(appId))
                || !published.datasetId().equals(id(datasetId, "datasetId"))) {
            throw new IllegalArgumentException("published Dataset identity/status mismatch");
        }
    }

    private static Long appId(Long value) {
        return BiRepositoryArguments.requireId(value, "appId");
    }

    private static Long id(Long value, String field) {
        return BiRepositoryArguments.requireId(value, field);
    }
}
