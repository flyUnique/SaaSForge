package io.saasforge.bi.adapter.persistence.mybatis.semantic;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

import io.saasforge.bi.application.release.BiPortableContent;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryArguments;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryTransactionGuard;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.semantic.BiDimension;
import io.saasforge.bi.domain.semantic.BiDimensionVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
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

public final class MybatisBiSemanticRepository implements BiSemanticRepository {
    @Override
    public List<BiMetricVersion> findPinnedMetrics(Long appId, List<Long> versionIds) {
        Long app = appId(appId);
        var ids = Objects.requireNonNull(versionIds, "versionIds").stream().map(value -> id(value, "versionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        java.util.function.Supplier<List<BiMetricVersionEntity>> direct = () -> BiLiveMapper.list(metricVersionMapper, new QueryWrapper<BiMetricVersionEntity>().eq("app_id", appId(appId)).in("id", ids));
        var rows = contentCache == null ? direct.get() : contentCache.readAll(BiNativeMetadataDefinitions.BI_METRIC_VERSION,
                CacheDataScope.app(app), direct, () -> metricVersionMapper.selectDescriptors(app, ids), metricVersionMapper::selectExactBodies);
        return rows.stream().map(converter::toDomain).toList();
    }

    @Override
    public List<BiDimensionVersion> findPinnedDimensions(Long appId, List<Long> versionIds) {
        Long app = appId(appId);
        var ids = Objects.requireNonNull(versionIds, "versionIds").stream().map(value -> id(value, "versionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        java.util.function.Supplier<List<BiDimensionVersionEntity>> direct = () -> BiLiveMapper.list(dimensionVersionMapper, new QueryWrapper<BiDimensionVersionEntity>().eq("app_id", appId(appId)).in("id", ids));
        var rows = contentCache == null ? direct.get() : contentCache.readAll(BiNativeMetadataDefinitions.BI_DIMENSION,
                CacheDataScope.app(app), direct, () -> dimensionVersionMapper.selectDescriptors(app, ids), dimensionVersionMapper::selectExactBodies);
        return rows.stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiDimensionVersion> findDimensionVersionByRevision(Long appId, Long resourceId, int revisionNo) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        var entity = BiLiveMapper.one(dimensionVersionMapper, new QueryWrapper<BiDimensionVersionEntity>()
                .eq("app_id", appId(appId)).eq("dimension_id", id(resourceId, "resourceId"))
                .eq("revision_no", revisionNo));
        return entity == null ? Optional.empty() : findPinnedDimension(appId, entity.getId());
    }

    @Override
    public List<BiMetricVersion> pageMetricVersions(Long appId, Long resourceId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        return BiLiveMapper.list(metricVersionMapper, new QueryWrapper<BiMetricVersionEntity>()
                .eq("app_id", appId(appId)).eq("metric_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED").orderByDesc("revision_no", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> converter.toDomain(row)).toList();
    }

    @Override
    public long countMetricVersions(Long appId, Long resourceId) {
        return metricVersionMapper.selectCount(new QueryWrapper<BiMetricVersionEntity>()
                .eq("app_id", appId(appId)).eq("metric_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED"));
    }

    @Override
    public List<BiDimensionVersion> pageDimensionVersions(Long appId, Long resourceId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        return BiLiveMapper.list(dimensionVersionMapper, new QueryWrapper<BiDimensionVersionEntity>()
                .eq("app_id", appId(appId)).eq("dimension_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED").orderByDesc("revision_no", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> converter.toDomain(row)).toList();
    }

    @Override
    public long countDimensionVersions(Long appId, Long resourceId) {
        return dimensionVersionMapper.selectCount(new QueryWrapper<BiDimensionVersionEntity>()
                .eq("app_id", appId(appId)).eq("dimension_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED"));
    }


    private static final String JSONB_HANDLER =
            "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler";

    private final BiSemanticMapper dimensionMapper;
    private final BiDimensionVersionMapper dimensionVersionMapper;
    private final BiMetricMapper metricMapper;
    private final BiMetricVersionMapper metricVersionMapper;
    private final BiSemanticEntityConverter converter;
    private final BiRepositoryTransactionGuard transactionGuard;
    private final NativeMetadataContentCache contentCache;

    public MybatisBiSemanticRepository(
            BiSemanticMapper dimensionMapper,
            BiDimensionVersionMapper dimensionVersionMapper,
            BiMetricMapper metricMapper,
            BiMetricVersionMapper metricVersionMapper,
            BiSemanticEntityConverter converter,
            DataSource dataSource
    ) {
        this(dimensionMapper, dimensionVersionMapper, metricMapper, metricVersionMapper, converter, dataSource, null);
    }

    public MybatisBiSemanticRepository(
            BiSemanticMapper dimensionMapper,
            BiDimensionVersionMapper dimensionVersionMapper,
            BiMetricMapper metricMapper,
            BiMetricVersionMapper metricVersionMapper,
            BiSemanticEntityConverter converter,
            DataSource dataSource,
            NativeMetadataContentCache contentCache
    ) {
        this.contentCache = contentCache;
        this.dimensionMapper = Objects.requireNonNull(dimensionMapper, "dimensionMapper");
        this.dimensionVersionMapper = Objects.requireNonNull(
                dimensionVersionMapper, "dimensionVersionMapper");
        this.metricMapper = Objects.requireNonNull(metricMapper, "metricMapper");
        this.metricVersionMapper = Objects.requireNonNull(metricVersionMapper, "metricVersionMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.transactionGuard = new BiRepositoryTransactionGuard(dataSource);
    }

    @Override
    public boolean publishNativeMetric(BiMetricVersion published, BiMetric target, Long priorPublishedVersionId, long expectedResourceVersionNo) {
        transactionGuard.requireActive();
        if (published.status() != BiVersionStatus.PUBLISHED) throw new IllegalArgumentException("native version must be PUBLISHED");
        if (!published.appId().equals(target.appId()) || !published.metricId().equals(target.id())
                || !published.versionId().equals(target.currentPublishedVersionId())
                || !published.audit().publishedBy().equals(target.updatedBy())
                || !published.audit().updatedAt().equals(target.updatedAt())) {
            throw new IllegalArgumentException("invalid installed parent state");
        }
        var stable = lockMetric(published.appId(), published.metricId()).orElse(null);
        if (stable == null || stable.versionNo() != expectedResourceVersionNo
                || !Objects.equals(stable.currentPublishedVersionId(), priorPublishedVersionId)
                || stable.updatedAt().isAfter(published.audit().updatedAt())) return false;
        if (target.versionNo() != expectedResourceVersionNo + 1) throw new IllegalArgumentException("invalid installed parent revision");
        if (metricVersionMapper.insert(converter.toEntity(published)) != 1) throw new BiRepositoryConflictException("Metric", published.metricId(), "insert native version");
        if (!switchNativeHead(target, priorPublishedVersionId, expectedResourceVersionNo)) {
            throw new BiRepositoryConflictException("Metric", published.metricId(), "switch native head");
        }
        if (priorPublishedVersionId != null && metricVersionMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiMetricVersionEntity>()
                        .set("status", "ARCHIVED").set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt()).setSql("version_no = version_no + 1")
                        .eq("app_id", published.appId()).eq("metric_id", published.metricId())
                        .eq("id", priorPublishedVersionId).eq("status", "PUBLISHED")) != 1) {
            throw new BiRepositoryConflictException("Metric", published.metricId(), "archive native predecessor");
        }
        return true;
    }

    @Override
    public boolean restoreNativeMetric(BiMetric restored, BiMetricVersion archivedCurrent,
            BiMetricVersion restoredPrevious, long expectedResourceVersionNo) {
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
    public boolean insertPinnedMetric(BiMetricVersion version, long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status() != BiVersionStatus.ARCHIVED) throw new IllegalArgumentException("pinned Metric must be ARCHIVED");
        var parent = lockMetric(version.appId(), version.metricId()).orElse(null);
        if (parent == null || parent.versionNo() != expectedParentVersionNo || parent.updatedAt().isAfter(version.audit().updatedAt())) return false;
        if (metricVersionMapper.insert(converter.toEntity(version)) != 1) {
            throw new BiRepositoryConflictException("Metric", version.metricId(), "insert exact pinned version");
        }
        return true;
    }

    @Override
    public boolean withdrawNativeMetric(BiMetricVersion withdrawn, long expectedVersionNo) {
        transactionGuard.requireActive();
        if (withdrawn.status() != BiVersionStatus.WITHDRAWN || withdrawn.versionNo() != expectedVersionNo + 1) {
            throw new IllegalArgumentException("invalid Metric withdrawal version");
        }
        var parent = lockMetric(withdrawn.appId(), withdrawn.metricId()).orElse(null);
        if (parent == null || withdrawn.versionId().equals(parent.currentPublishedVersionId())) return false;
        return metricVersionMapper.update(null, new UpdateWrapper<BiMetricVersionEntity>()
                .set("status", "WITHDRAWN").set("updated_by_type", withdrawn.audit().updatedByType().name()).set("updated_by", withdrawn.audit().updatedBy()).set("updated_at", withdrawn.audit().updatedAt()).set("version_no", withdrawn.versionNo())
                .eq("app_id", withdrawn.appId()).eq("metric_id", parent.id()).eq("id", withdrawn.versionId())
                .eq("status", "ARCHIVED").eq("content_digest", withdrawn.contentDigest()).eq("version_no", expectedVersionNo)) == 1;
    }

    private void restoreNativeStatus(BiMetric parent, BiMetricVersion version, BiVersionStatus expected, BiVersionStatus target) {
        if (!parent.appId().equals(version.appId()) || !parent.id().equals(version.metricId()) || version.status() != target) {
            throw new IllegalArgumentException("invalid native version restoration");
        }
        if (metricVersionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiMetricVersionEntity>()
                .set("status", target.name()).set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at", version.audit().updatedAt()).set("version_no", version.versionNo())
                .eq("app_id", parent.appId()).eq("metric_id", parent.id()).eq("id", version.versionId())
                .eq("status", expected.name()).eq("content_digest", version.contentDigest()).eq("version_no", version.versionNo() - 1)) != 1) {
            throw new BiRepositoryConflictException("Metric", parent.id(), "restore native version");
        }
    }

    private boolean switchNativeHead(BiMetric target, Long expectedVersion, long expectedResourceVersionNo) {
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiMetricEntity>()
                .set("current_published_version_id", target.currentPublishedVersionId()).set("enabled", target.enabled())
                .set("metric_name", target.name()).set("description", target.description())
                .set("updated_by", target.updatedBy()).set("updated_at", target.updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id", appId(target.appId())).eq("id", id(target.id(), "resourceId"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedResourceVersionNo)).le("updated_at", target.updatedAt());
        if (expectedVersion == null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id", expectedVersion);
        return metricMapper.update(null, update) == 1;
    }

    @Override
    public boolean publishNativeDimension(BiDimensionVersion version, BiDimension target, Long previousVersionId, long expectedVersionNo) {
        transactionGuard.requireActive();
        if (version.status() != BiVersionStatus.PUBLISHED || !version.appId().equals(target.appId())
                || !version.dimensionId().equals(target.id()) || !version.versionId().equals(target.currentPublishedVersionId())
                || !version.audit().publishedBy().equals(target.updatedBy()) || !version.audit().updatedAt().equals(target.updatedAt())) {
            throw new IllegalArgumentException("invalid installed Dimension parent state");
        }
        var parent = lockDimension(version.appId(), version.dimensionId()).orElse(null);
        if (parent == null || parent.versionNo() != expectedVersionNo
                || !Objects.equals(parent.currentPublishedVersionId(), previousVersionId) || parent.updatedAt().isAfter(target.updatedAt())) return false;
        if (target.versionNo() != expectedVersionNo + 1) throw new IllegalArgumentException("invalid Dimension parent revision");
        if (dimensionVersionMapper.insert(converter.toEntity(version)) != 1) throw new BiRepositoryConflictException("Dimension", target.id(), "insert native version");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDimensionEntity>()
                .set("current_published_version_id", target.currentPublishedVersionId()).set("enabled", target.enabled())
                .set("dimension_name", target.name()).set("description", target.description())
                .set("updated_by", target.updatedBy()).set("updated_at", target.updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id", target.appId()).eq("id", target.id()).eq("version_no", expectedVersionNo);
        if (previousVersionId == null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id", previousVersionId);
        if (dimensionMapper.update(null, update) != 1) throw new BiRepositoryConflictException("Dimension", target.id(), "switch native head");
        if (previousVersionId != null && dimensionVersionMapper.update(null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDimensionVersionEntity>()
                        .set("status", "ARCHIVED").set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at", version.audit().updatedAt()).setSql("version_no = version_no + 1")
                        .eq("app_id", target.appId()).eq("dimension_id", target.id()).eq("id", previousVersionId).eq("status", "PUBLISHED")) != 1) {
            throw new BiRepositoryConflictException("Dimension", target.id(), "archive native predecessor");
        }
        return true;
    }

    @Override
    public boolean insertPinnedDimension(BiDimensionVersion version, long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status() != BiVersionStatus.ARCHIVED) throw new IllegalArgumentException("pinned Dimension must be ARCHIVED");
        var parent = lockDimension(version.appId(), version.dimensionId()).orElse(null);
        if (parent == null || parent.versionNo() != expectedParentVersionNo || parent.updatedAt().isAfter(version.audit().updatedAt())) return false;
        if (dimensionVersionMapper.insert(converter.toEntity(version)) != 1) {
            throw new BiRepositoryConflictException("Dimension", version.dimensionId(), "insert exact pinned version");
        }
        return true;
    }

    @Override
    public boolean restoreNativeDimension(BiDimension target, BiDimensionVersion archivedCurrent,
            BiDimensionVersion restoredPrevious, long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (target.versionNo() != expectedParentVersionNo + 1
                || !Objects.equals(target.currentPublishedVersionId(), restoredPrevious == null ? null : restoredPrevious.versionId())) {
            throw new IllegalArgumentException("invalid Dimension restoration head");
        }
        var parent = lockDimension(target.appId(), target.id()).orElse(null);
        Long departingId = archivedCurrent == null ? null : archivedCurrent.versionId();
        if (parent == null || parent.versionNo() != expectedParentVersionNo
                || !Objects.equals(parent.currentPublishedVersionId(), departingId) || parent.updatedAt().isAfter(target.updatedAt())) return false;
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDimensionEntity>()
                .set("current_published_version_id", target.currentPublishedVersionId()).set("enabled", target.enabled())
                .set("dimension_name", target.name()).set("description", target.description())
                .set("updated_by", target.updatedBy()).set("updated_at", target.updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id", target.appId()).eq("id", target.id()).eq("version_no", expectedParentVersionNo);
        if (departingId == null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id", departingId);
        if (dimensionMapper.update(null, update) != 1) throw new BiRepositoryConflictException("Dimension", target.id(), "restore native head");
        boolean sameVersion = archivedCurrent != null && restoredPrevious != null
                && archivedCurrent.versionId().equals(restoredPrevious.versionId());
        if (!sameVersion) {
            if (archivedCurrent != null) restoreDimensionStatus(target, archivedCurrent, BiVersionStatus.PUBLISHED);
            if (restoredPrevious != null) restoreDimensionStatus(target, restoredPrevious, BiVersionStatus.ARCHIVED);
        }
        return true;
    }

    private void restoreDimensionStatus(BiDimension parent, BiDimensionVersion version, BiVersionStatus expectedStatus) {
        if (!parent.appId().equals(version.appId()) || !parent.id().equals(version.dimensionId())
                || (expectedStatus == BiVersionStatus.PUBLISHED && version.status() != BiVersionStatus.ARCHIVED)
                || (expectedStatus == BiVersionStatus.ARCHIVED && version.status() != BiVersionStatus.PUBLISHED)) {
            throw new IllegalArgumentException("invalid Dimension restoration version");
        }
        if (dimensionVersionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDimensionVersionEntity>()
                .set("status", version.status().name()).set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at", version.audit().updatedAt()).set("version_no", version.versionNo())
                .eq("app_id", parent.appId()).eq("dimension_id", parent.id()).eq("id", version.versionId())
                .eq("status", expectedStatus.name()).eq("content_digest", version.contentDigest()).eq("version_no", version.versionNo() - 1)) != 1) {
            throw new BiRepositoryConflictException("Dimension", parent.id(), "restore native version");
        }
    }

    @Override
    public boolean withdrawNativeDimension(BiDimensionVersion withdrawn, long expectedVersionNo) {
        transactionGuard.requireActive();
        if (withdrawn.status() != BiVersionStatus.WITHDRAWN || withdrawn.versionNo() != expectedVersionNo + 1) {
            throw new IllegalArgumentException("invalid Dimension withdrawal version");
        }
        var parent = lockDimension(withdrawn.appId(), withdrawn.dimensionId()).orElse(null);
        if (parent == null || withdrawn.versionId().equals(parent.currentPublishedVersionId())) return false;
        return dimensionVersionMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<BiDimensionVersionEntity>()
                .set("status", "WITHDRAWN").set("updated_by_type", withdrawn.audit().updatedByType().name()).set("updated_by", withdrawn.audit().updatedBy()).set("updated_at", withdrawn.audit().updatedAt()).set("version_no", withdrawn.versionNo())
                .eq("app_id", withdrawn.appId()).eq("dimension_id", parent.id()).eq("id", withdrawn.versionId())
                .eq("status", "ARCHIVED").eq("content_digest", withdrawn.contentDigest()).eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public Optional<BiDimension> findDimensionByCode(Long appId, Long datasetId, String dimensionCode) {
        return Optional.ofNullable(BiLiveMapper.one(dimensionMapper, new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<BiDimensionEntity>()
                .eq("app_id", appId(appId)).eq("dataset_id", id(datasetId, "datasetId"))
                .eq("dimension_code", BiRepositoryArguments.requireText(dimensionCode, "dimensionCode")))).map(converter::toDomain);
    }

    @Override
    public int nextDimensionRevisionNo(Long appId, Long dimensionId) {
        return dimensionVersionMapper.nextRevisionNo(appId(appId), id(dimensionId, "dimensionId"));
    }

    @Override
    public Optional<BiDimensionVersion> findInstalledDimension(Long appId, Long installationId, Long versionId) {
        if (dimensionVersionMapper.countSeal(appId(appId), id(installationId, "installationId"), id(versionId, "versionId")) != 1) return Optional.empty();
        return findPinnedDimension(appId, versionId).filter(version -> version.status() == BiVersionStatus.SEALED);
    }

    @Override
    public Optional<BiDimensionVersion> findPreparedDimensionVersion(Long appId, Long dimensionId,
            io.saasforge.metadata.installation.NativeInstallationReference installation) {
        Long versionId = dimensionVersionMapper.findPreparedVersionId(appId(appId), id(dimensionId, "dimensionId"),
                installation.installationId(), installation.planRevision(), installation.materialDigest());
        return versionId == null ? Optional.empty() : findInstalledDimension(appId, installation.installationId(), versionId);
    }

    @Override
    public Optional<BiPortableContent.Dimension> findInstalledDimensionContent(Long appId, Long installationId, Long versionId) {
        return Optional.ofNullable(dimensionVersionMapper.findInstalledContent(appId(appId), id(installationId, "installationId"), id(versionId, "versionId")))
                .map(converter::readInstalledDimensionContent);
    }

    @Override
    public void insertSealedDimension(BiDimensionVersion version, BiPortableContent.Dimension content,
            io.saasforge.metadata.installation.NativeInstallationReference installation, Long actorId, Instant now) {
        transactionGuard.requireActive();
        if (version.status() != BiVersionStatus.SEALED || !actorId.equals(version.audit().createdBy())
                || !now.equals(version.audit().updatedAt())) throw new IllegalArgumentException("invalid Dimension installation seal");
        if (dimensionVersionMapper.insert(converter.toEntity(version)) != 1
                || dimensionVersionMapper.insertSeal(version.appId(), installation.installationId(), version.dimensionId(), version.versionId(),
                        installation.planRevision(), installation.materialDigest(), converter.writeInstalledDimensionContent(content), actorId, now) != 1) {
            throw new BiRepositoryConflictException("Dimension", version.dimensionId(), "prepare native installation");
        }
    }

    @Override
    public Optional<BiDimension> findDimension(Long appId, Long dimensionId) {
        return Optional.ofNullable(BiLiveMapper.one(dimensionMapper, new QueryWrapper<BiDimensionEntity>()
                        .eq("app_id", appId(appId)).eq("id", id(dimensionId, "dimensionId"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiMetric> findMetric(Long appId, Long metricId) {
        return Optional.ofNullable(BiLiveMapper.one(metricMapper, new QueryWrapper<BiMetricEntity>()
                        .eq("app_id", appId(appId)).eq("id", id(metricId, "metricId"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiMetric> findMetricByCode(
            Long appId, Long datasetId, String metricCode
    ) {
        return Optional.ofNullable(BiLiveMapper.one(metricMapper, new QueryWrapper<BiMetricEntity>()
                        .eq("app_id", appId(appId))
                        .eq("dataset_id", id(datasetId, "datasetId"))
                        .eq("metric_code", BiRepositoryArguments.requireText(
                                metricCode, "metricCode"))))
                .map(converter::toDomain);
    }

    @Override
    public List<BiDimension> lockDimensions(Long appId, List<Long> dimensionIds) {
        transactionGuard.requireActive();
        Long app = appId(appId);
        List<Long> ids = dimensionIds.stream().map(value -> id(value, "dimensionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        return BiLiveMapper.list(dimensionMapper, new QueryWrapper<BiDimensionEntity>()
                        .eq("app_id", app).in("id", ids).orderByAsc("id").last("for update"))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public List<BiMetric> lockMetrics(Long appId, List<Long> metricIds) {
        transactionGuard.requireActive();
        Long app = appId(appId);
        List<Long> ids = metricIds.stream().map(value -> id(value, "metricId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        return BiLiveMapper.list(metricMapper, new QueryWrapper<BiMetricEntity>()
                        .eq("app_id", app).in("id", ids).orderByAsc("id").last("for update"))
                .stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiDimension> lockDimension(Long appId, Long dimensionId) {
        transactionGuard.requireActive();
        return Optional.ofNullable(BiLiveMapper.one(dimensionMapper,
                        new QueryWrapper<BiDimensionEntity>()
                                .eq("app_id", appId(appId))
                                .eq("id", id(dimensionId, "dimensionId"))
                                .last("for update")))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiMetric> lockMetric(Long appId, Long metricId) {
        transactionGuard.requireActive();
        return Optional.ofNullable(BiLiveMapper.one(metricMapper,
                        new QueryWrapper<BiMetricEntity>()
                                .eq("app_id", appId(appId))
                                .eq("id", id(metricId, "metricId"))
                                .last("for update")))
                .map(converter::toDomain);
    }

    @Override
    public long countDimensions(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus
    ) {
        return dimensionMapper.selectCount(dimensionPageQuery(
                appId, datasetId, keyword, enabled, versionStatus));
    }

    @Override
    public List<BiDimension> listDimensions(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus, int offset, int limit
    ) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiDimensionEntity> query = dimensionPageQuery(
                appId, datasetId, keyword, enabled, versionStatus);
        query.orderByAsc("dimension_code", "id").last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(dimensionMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public long countMetrics(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus
    ) {
        return metricMapper.selectCount(metricPageQuery(
                appId, datasetId, keyword, enabled, versionStatus));
    }

    @Override
    public List<BiMetric> listMetrics(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus, int offset, int limit
    ) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiMetricEntity> query = metricPageQuery(
                appId, datasetId, keyword, enabled, versionStatus);
        query.orderByAsc("metric_code", "id").last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(metricMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiDimensionVersion> findCurrentPublishedDimension(
            Long appId, Long dimensionId
    ) {
        BiDimension stable = findDimension(appId, dimensionId).orElse(null);
        return stable == null || stable.currentPublishedVersionId() == null ? Optional.empty()
                : findDimensionVersion(appId, stable.currentPublishedVersionId(),
                        BiVersionStatus.PUBLISHED, false);
    }

    @Override
    public Optional<BiMetricVersion> findCurrentPublishedMetric(Long appId, Long metricId) {
        BiMetric stable = findMetric(appId, metricId).orElse(null);
        return stable == null || stable.currentPublishedVersionId() == null ? Optional.empty()
                : findMetricVersion(appId, stable.currentPublishedVersionId(),
                        BiVersionStatus.PUBLISHED, false);
    }

    @Override
    public Optional<BiDimensionVersion> findDimensionDraftAggregate(
            Long appId,
            Long dimensionId
    ) {
        return Optional.ofNullable(BiLiveMapper.one(dimensionVersionMapper,
                        new QueryWrapper<BiDimensionVersionEntity>()
                                .eq("app_id", appId(appId))
                                .eq("dimension_id", id(dimensionId, "dimensionId"))
                                .eq("status", BiVersionStatus.DRAFT.name())))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiMetricVersion> findMetricDraftAggregate(Long appId, Long metricId) {
        return Optional.ofNullable(BiLiveMapper.one(metricVersionMapper,
                        new QueryWrapper<BiMetricVersionEntity>()
                                .eq("app_id", appId(appId))
                                .eq("metric_id", id(metricId, "metricId"))
                                .eq("status", BiVersionStatus.DRAFT.name())))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiDimensionVersion> lockDimensionDraftAggregate(Long appId, Long versionId) {
        transactionGuard.requireActive();
        return findDimensionVersion(appId, versionId, BiVersionStatus.DRAFT, true);
    }

    @Override
    public Optional<BiMetricVersion> lockMetricDraftAggregate(Long appId, Long versionId) {
        transactionGuard.requireActive();
        return findMetricVersion(appId, versionId, BiVersionStatus.DRAFT, true);
    }

    @Override
    public Optional<BiDimensionVersion> findPinnedDimension(Long appId, Long versionId) {
        return findDimensionVersion(appId, versionId, null, false);
    }

    @Override
    public Optional<BiMetricVersion> findPinnedMetric(Long appId, Long versionId) {
        return findMetricVersion(appId, versionId, null, false);
    }

    @Override
    public Optional<BiMetricVersion> findMetricVersionByRevision(
            Long appId, Long metricId, int revisionNo
    ) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        return Optional.ofNullable(BiLiveMapper.one(metricVersionMapper,
                        new QueryWrapper<BiMetricVersionEntity>()
                                .eq("app_id", appId(appId))
                                .eq("metric_id", id(metricId, "metricId"))
                                .eq("revision_no", revisionNo)))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiMetricVersion> findInstalledMetric(
            Long appId, Long installationId, Long versionId
    ) {
        Long requiredAppId = appId(appId);
        Long requiredInstallationId = id(installationId, "installationId");
        Long requiredVersionId = id(versionId, "versionId");
        if (metricVersionMapper.countSeal(
                requiredAppId, requiredInstallationId, requiredVersionId) != 1L) {
            return Optional.empty();
        }
        return findMetricVersion(
                requiredAppId, requiredVersionId, BiVersionStatus.SEALED, false);
    }

    @Override
    public int nextMetricRevisionNo(Long appId, Long metricId) {
        transactionGuard.requireActive();
        return metricVersionMapper.nextRevisionNo(appId(appId), id(metricId, "metricId"));
    }

    @Override
    public void insertDimension(BiDimension dimension) {
        dimensionMapper.insert(converter.toEntity(Objects.requireNonNull(dimension, "dimension")));
    }

    @Override
    public void insertMetric(BiMetric metric) {
        metricMapper.insert(converter.toEntity(Objects.requireNonNull(metric, "metric")));
    }

    @Override
    public boolean updateDimensionMetadata(
            Long appId, Long dimensionId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        return updateStable(dimensionMapper, "dimension_name", appId, dimensionId, name,
                description, actorId, updatedAt, expectedVersionNo);
    }

    @Override
    public boolean updateMetricMetadata(
            Long appId, Long metricId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        return updateStable(metricMapper, "metric_name", appId, metricId, name,
                description, actorId, updatedAt, expectedVersionNo);
    }

    @Override
    public boolean updateDimensionEnabled(
            Long appId, Long dimensionId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        return updateEnabled(dimensionMapper, appId, dimensionId, enabled, actorId,
                updatedAt, expectedVersionNo);
    }

    @Override
    public boolean updateMetricEnabled(
            Long appId, Long metricId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        return updateEnabled(metricMapper, appId, metricId, enabled, actorId,
                updatedAt, expectedVersionNo);
    }

    @Override
    public void insertDimensionDraft(BiDimensionVersion draft) {
        requireDraft(draft.status());
        dimensionVersionMapper.insert(converter.toEntity(draft));
    }

    @Override
    public void insertMetricDraft(BiMetricVersion draft) {
        requireDraft(draft.status());
        metricVersionMapper.insert(converter.toEntity(draft));
    }

    @Override
    public Optional<BiPortableContent.Metric> findInstalledMetricContent(Long appId, Long installationId, Long versionId) {
        return Optional.ofNullable(metricVersionMapper.findInstalledContent(appId(appId), id(installationId, "installationId"), id(versionId, "versionId")))
                .map(converter::readInstalledMetricContent);
    }

    @Override
    public void insertSealedMetric(
            BiMetricVersion sealed,
            BiPortableContent.Metric content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            Long actorId,
            Instant sealedAt
    ) {
        transactionGuard.requireActive();
        Objects.requireNonNull(sealed, "sealed");
        if (sealed.status() != BiVersionStatus.SEALED
                || sealed.audit().publishedBy() != null
                || sealed.audit().publishedAt() != null) {
            throw new IllegalArgumentException("sealed status and created-only audit are required");
        }
        metricVersionMapper.insert(converter.toEntity(sealed));
        metricVersionMapper.insertSeal(
                sealed.appId(), installation.installationId(), sealed.datasetId(),
                sealed.metricId(), sealed.versionId(), id(actorId, "actorId"),
                BiRepositoryArguments.requireInstant(sealedAt, "sealedAt"),installation.planRevision(),installation.materialDigest(),converter.writeInstalledMetricContent(content));
    }

    @Override
    public Optional<BiMetricVersion> findPreparedMetricVersion(Long appId,Long resourceId,io.saasforge.metadata.installation.NativeInstallationReference installation) {
        Objects.requireNonNull(installation,"installation");
        Long versionId = metricVersionMapper.findPreparedVersionId(appId(appId),id(resourceId,"resourceId"),
                installation.installationId(),installation.planRevision(),installation.materialDigest());
        return versionId == null ? Optional.empty() : findInstalledMetric(appId,installation.installationId(),versionId);
    }

    @Override
    public boolean replaceDimensionDraft(BiDimensionVersion draft, long expectedVersionNo) {
        requireDraft(draft.status());
        BiDimensionVersionEntity entity = converter.toEntity(draft);
        UpdateWrapper<BiDimensionVersionEntity> update = new UpdateWrapper<>();
        update.set("dataset_id", entity.getDatasetId())
                .set("dataset_version_id", entity.getDatasetVersionId())
                .set("source_column", entity.getSourceColumn())
                .set("value_type", entity.getValueType())
                .set("semantic_type", entity.getSemanticType())
                .set("time_granularity_payload", entity.getTimeGranularityPayload(), JSONB_HANDLER)
                .set("analysis_time_zone", entity.getAnalysisTimeZone())
                .set("temporal_semantics", entity.getTemporalSemantics())
                .set("allowed_filter_ops_payload", entity.getAllowedFilterOpsPayload(), JSONB_HANDLER)
                .set("format_payload", entity.getFormatPayload(), JSONB_HANDLER)
                .set("default_sort", entity.getDefaultSort());
        update.set("updated_by_type", entity.getUpdatedByType()).set("updated_by", entity.getUpdatedBy());
        return replaceDraft(dimensionVersionMapper, update, draft.appId(), draft.versionId(),
                "dimension_id", draft.dimensionId(), entity.getContentDigest(),
                entity.getUpdatedAt(), expectedVersionNo);
    }

    @Override
    public boolean replaceMetricDraft(BiMetricVersion draft, long expectedVersionNo) {
        requireDraft(draft.status());
        BiMetricVersionEntity entity = converter.toEntity(draft);
        UpdateWrapper<BiMetricVersionEntity> update = new UpdateWrapper<>();
        update.set("dataset_id", entity.getDatasetId())
                .set("dataset_version_id", entity.getDatasetVersionId())
                .set("source_column", entity.getSourceColumn())
                .set("aggregation", entity.getAggregation())
                .set("result_type", entity.getResultType())
                .set("format_payload", entity.getFormatPayload(), JSONB_HANDLER)
                .set("empty_value_policy", entity.getEmptyValuePolicy());
        update.set("updated_by_type", entity.getUpdatedByType()).set("updated_by", entity.getUpdatedBy());
        return replaceDraft(metricVersionMapper, update, draft.appId(), draft.versionId(),
                "metric_id", draft.metricId(), entity.getContentDigest(),
                entity.getUpdatedAt(), expectedVersionNo);
    }

    @Override
    public boolean saveDimensionValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    ) {
        Objects.requireNonNull(validation, "validation");
        Instant requiredUpdatedAt = BiRepositoryArguments.requireInstant(updatedAt, "updatedAt");
        if (requiredUpdatedAt.isBefore(validation.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        BiDimensionVersionEntity values = new BiDimensionVersionEntity();
        converter.writeValidation(values, validation);
        return dimensionVersionMapper.update(null, new UpdateWrapper<BiDimensionVersionEntity>()
                .set("validation_status", values.getValidationStatus())
                .set("validated_digest", validation.validatedDigest())
                .set("validation_summary_payload", values.getValidationSummaryPayload(),
                        JSONB_HANDLER)
                .set("validated_at", validation.validatedAt())
                .set("updated_by_type", "SYS_USER").set("updated_by", id(actorId, "actorId"))
                .set("updated_at", requiredUpdatedAt)
                .setSql("version_no = version_no + 1")
                .eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("content_digest", validation.validatedDigest())
                .le("created_at", validation.validatedAt())
                .le("updated_at", requiredUpdatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean saveMetricValidation(
            Long appId,
            Long versionId,
            BiValidationResult validation,
            Long actorId,
            Instant updatedAt,
            long expectedVersionNo
    ) {
        Objects.requireNonNull(validation, "validation");
        Instant requiredUpdatedAt = BiRepositoryArguments.requireInstant(updatedAt, "updatedAt");
        if (requiredUpdatedAt.isBefore(validation.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        BiMetricVersionEntity values = new BiMetricVersionEntity();
        converter.writeValidation(values, validation);
        return metricVersionMapper.update(null, new UpdateWrapper<BiMetricVersionEntity>()
                .set("validation_status", values.getValidationStatus())
                .set("validated_digest", validation.validatedDigest())
                .set("validation_summary_payload", values.getValidationSummaryPayload(),
                        JSONB_HANDLER)
                .set("validated_at", validation.validatedAt())
                .set("updated_by_type", "SYS_USER").set("updated_by", id(actorId, "actorId"))
                .set("updated_at", requiredUpdatedAt)
                .setSql("version_no = version_no + 1")
                .eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("content_digest", validation.validatedDigest())
                .le("created_at", validation.validatedAt())
                .le("updated_at", requiredUpdatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean discardDimensionDraft(Long appId, Long versionId, long expectedVersionNo) {
        return discardDraft(dimensionVersionMapper, appId, versionId, expectedVersionNo);
    }

    @Override
    public boolean discardMetricDraft(Long appId, Long versionId, long expectedVersionNo) {
        return discardDraft(metricVersionMapper, appId, versionId, expectedVersionNo);
    }

    @Override
    public boolean publishDimension(
            Long appId, Long dimensionId, BiDimensionVersion published,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        transactionGuard.requireActive();
        requirePublished(published.status(), published.appId(), published.dimensionId(),
                appId, dimensionId, "Dimension");
        return publish("Dimension", dimensionVersionMapper, dimensionMapper, "dimension_id", appId,
                dimensionId, published.versionId(), published.contentDigest(),
                published.audit().publishedBy(), published.audit().publishedAt(), published.audit().updatedBy(),
                published.audit().updatedAt(), published.versionNo(), priorPublishedVersionId,
                expectedResourceVersionNo);
    }

    @Override
    public boolean publishMetric(
            Long appId, Long metricId, BiMetricVersion published,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        transactionGuard.requireActive();
        requirePublished(published.status(), published.appId(), published.metricId(),
                appId, metricId, "Metric");
        return publish("Metric", metricVersionMapper, metricMapper, "metric_id", appId, metricId,
                published.versionId(), published.contentDigest(), published.audit().publishedBy(),
                published.audit().publishedAt(), published.audit().updatedBy(), published.audit().updatedAt(),
                published.versionNo(), priorPublishedVersionId, expectedResourceVersionNo);
    }

    private QueryWrapper<BiDimensionEntity> dimensionPageQuery(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus
    ) {
        QueryWrapper<BiDimensionEntity> query = new QueryWrapper<>();
        pageFilter(query, "bi_dimension", "dimension_code", "dimension_name",
                "bi_dimension_version", "dimension_id", appId, datasetId, keyword,
                enabled, versionStatus);
        return query;
    }

    private QueryWrapper<BiMetricEntity> metricPageQuery(
            Long appId, Long datasetId, String keyword, Boolean enabled,
            BiVersionStatus versionStatus
    ) {
        QueryWrapper<BiMetricEntity> query = new QueryWrapper<>();
        pageFilter(query, "bi_metric", "metric_code", "metric_name", "bi_metric_version",
                "metric_id", appId, datasetId, keyword, enabled, versionStatus);
        return query;
    }

    private static <T> void pageFilter(
            QueryWrapper<T> query, String table, String codeColumn, String nameColumn,
            String versionTable, String parentColumn, Long appId, Long datasetId,
            String keyword, Boolean enabled, BiVersionStatus versionStatus
    ) {
        query.eq("app_id", appId(appId));
        if (datasetId != null) {
            query.eq("dataset_id", id(datasetId, "datasetId"));
        }
        String normalized = BiRepositoryArguments.keyword(keyword);
        if (normalized != null) {
            query.and(part -> part.apply("lower(" + codeColumn + ") like {0}",
                            "%" + normalized + "%")
                    .or().apply("lower(" + nameColumn + ") like {0}",
                            "%" + normalized + "%"));
        }
        if (enabled != null) {
            query.eq("enabled", enabled);
        }
        if (versionStatus != null) {
            query.exists("select 1 from " + versionTable + " v where v.app_id = "
                    + table + ".app_id and v." + parentColumn + " = " + table
                    + ".id and v.status = {0}", versionStatus.name());
        }
    }

    private Optional<BiDimensionVersion> findDimensionVersion(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        QueryWrapper<BiDimensionVersionEntity> query = versionQuery(appId, versionId, status, lock);
        if (contentCache == null || lock) return Optional.ofNullable(BiLiveMapper.one(dimensionVersionMapper, query)).map(converter::toDomain);
        return Optional.ofNullable(contentCache.read(BiNativeMetadataDefinitions.BI_DIMENSION, CacheDataScope.app(appId(appId)),
                () -> BiLiveMapper.one(dimensionVersionMapper, query),
                () -> dimensionVersionMapper.selectDescriptor(appId(appId), id(versionId, "versionId"), status == null ? null : status.name()),
                dimensionVersionMapper::selectExactBodies)).map(converter::toDomain);
    }

    private Optional<BiMetricVersion> findMetricVersion(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        QueryWrapper<BiMetricVersionEntity> query = versionQuery(appId, versionId, status, lock);
        if (contentCache == null || lock) return Optional.ofNullable(BiLiveMapper.one(metricVersionMapper, query)).map(converter::toDomain);
        return Optional.ofNullable(contentCache.read(BiNativeMetadataDefinitions.BI_METRIC_VERSION, CacheDataScope.app(appId(appId)),
                () -> BiLiveMapper.one(metricVersionMapper, query),
                () -> metricVersionMapper.selectDescriptor(appId(appId), id(versionId, "versionId"), status == null ? null : status.name()),
                metricVersionMapper::selectExactBodies)).map(converter::toDomain);
    }

    private static <T> QueryWrapper<T> versionQuery(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        QueryWrapper<T> query = new QueryWrapper<T>().eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"));
        if (status != null) {
            query.eq("status", status.name());
        }
        if (lock) {
            query.last("for update");
        }
        return query;
    }

    private static <T> boolean updateStable(
            BaseMapper<T> mapper, String nameColumn, Long appId, Long stableId, String name,
            String description, Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        return mapper.update(null, new UpdateWrapper<T>()
                .set(nameColumn, BiRepositoryArguments.requireText(name, "name"))
                .set("description", description).set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(stableId, "stableId"))
                .le("updated_at", updatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    private static <T> boolean updateEnabled(
            BaseMapper<T> mapper, Long appId, Long stableId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        return mapper.update(null, new UpdateWrapper<T>().set("enabled", enabled)
                .set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(stableId, "stableId"))
                .le("updated_at", updatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    private static <T> boolean replaceDraft(
            BaseMapper<T> mapper, UpdateWrapper<T> update, Long appId, Long versionId,
            String parentColumn, Long parentId, String contentDigest, Instant updatedAt,
            long expectedVersionNo
    ) {
        update.set("content_digest", contentDigest).set("validation_status", null)
                .set("validated_digest", null).set("validation_summary_payload", null)
                .set("validated_at", null).set("updated_at", updatedAt)
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"))
                .eq(parentColumn, id(parentId, "parentId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .le("updated_at", updatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo));
        return mapper.update(null, update) == 1;
    }

    private static <T> boolean discardDraft(
            BaseMapper<T> mapper, Long appId, Long versionId, long expectedVersionNo
    ) {
        return mapper.delete(new QueryWrapper<T>().eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    private static <V, S> boolean publish(
            String resource, BaseMapper<V> versionMapper, BaseMapper<S> stableMapper,
            String parentColumn,
            Long appId, Long stableId, Long versionId, String digest, Long publishedBy,
            Instant publishedAt, Long updatedBy, Instant updatedAt, long versionNo,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        UpdateWrapper<S> stableUpdate = new UpdateWrapper<S>()
                .set("current_published_version_id", versionId).set("updated_by", publishedBy)
                .set("updated_at", updatedAt).setSql("version_no = version_no + 1")
                .eq("app_id", appId(appId)).eq("id", id(stableId, "stableId"))
                .le("updated_at", updatedAt)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedResourceVersionNo));
        if (priorPublishedVersionId == null) {
            stableUpdate.isNull("current_published_version_id");
        } else {
            stableUpdate.eq("current_published_version_id", priorPublishedVersionId);
        }
        if (stableMapper.update(null, stableUpdate) != 1) {
            return false;
        }
        if (versionMapper.update(null, new UpdateWrapper<V>()
                .set("status", BiVersionStatus.PUBLISHED.name()).set("published_by", publishedBy)
                .set("published_at", publishedAt).set("updated_by_type", "SYS_USER")
                .set("updated_by", id(updatedBy, "updatedBy")).set("updated_at", updatedAt)
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq(parentColumn, id(stableId, "stableId")).eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name()).eq("content_digest", digest)
                .eq("validation_status", "VALID").eq("validated_digest", digest)
                .le("updated_at", updatedAt)
                .eq("version_no", versionNo)) != 1) {
            throw new BiRepositoryConflictException(
                    resource, stableId, "promote validated draft");
        }
        if (priorPublishedVersionId != null && versionMapper.update(null,
                new UpdateWrapper<V>().set("status", BiVersionStatus.ARCHIVED.name())
                        .set("updated_by_type", "SYS_USER").set("updated_by", id(updatedBy, "updatedBy"))
                        .set("updated_at", updatedAt).setSql("version_no = version_no + 1")
                        .eq("app_id", appId(appId)).eq(parentColumn, id(stableId, "stableId"))
                        .eq("id", id(priorPublishedVersionId, "priorPublishedVersionId"))
                        .eq("status", BiVersionStatus.PUBLISHED.name())
                        .le("updated_at", updatedAt)
                        .le("published_at", updatedAt)) != 1) {
            throw new BiRepositoryConflictException(
                    resource, stableId, "archive prior published version");
        }
        return true;
    }

    private static void requireDraft(BiVersionStatus status) {
        if (status != BiVersionStatus.DRAFT) {
            throw new IllegalArgumentException("draft status is required");
        }
    }

    private static void requirePublished(
            BiVersionStatus status, Long actualAppId, Long actualParentId,
            Long appId, Long parentId, String type
    ) {
        if (status != BiVersionStatus.PUBLISHED || !actualAppId.equals(appId(appId))
                || !actualParentId.equals(id(parentId, "parentId"))) {
            throw new IllegalArgumentException("published " + type + " identity/status mismatch");
        }
    }

    private static Long appId(Long value) {
        return BiRepositoryArguments.requireId(value, "appId");
    }

    private static Long id(Long value, String field) {
        return BiRepositoryArguments.requireId(value, field);
    }
}
