package io.saasforge.bi.adapter.persistence.mybatis.chart;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryArguments;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryTransactionGuard;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.port.BiChartRepository;
import io.saasforge.bi.domain.chart.BiChart;
import io.saasforge.bi.domain.chart.BiChartVersion;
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

public final class MybatisBiChartRepository implements BiChartRepository {
    @Override
    public List<BiChartVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        Long app = appId(appId);
        var ids = Objects.requireNonNull(versionIds, "versionIds").stream().map(value -> id(value, "versionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        java.util.function.Supplier<List<BiChartVersionEntity>> direct = () -> directRows(appId, ids);
        var rows = contentCache == null ? direct.get() : contentCache.readAll(BiNativeMetadataDefinitions.BI_CHART,
                CacheDataScope.app(app), direct, () -> versionMapper.selectDescriptors(app, ids), this::exactBodies);
        return rows.stream().map(converter::toCachedDomain).toList();
    }

    @Override
    public Optional<BiChartVersion> findVersionByRevision(Long appId, Long resourceId, int revisionNo) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        var entity = BiLiveMapper.one(versionMapper, new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("chart_id", id(resourceId, "resourceId"))
                .eq("revision_no", revisionNo));
        return entity == null ? Optional.empty() : findPinnedAggregate(appId, entity.getId());
    }

    @Override
    public int nextRevisionNo(Long appId,Long chartId) {
        return versionMapper.nextRevisionNo(appId(appId),id(chartId,"chartId"));
    }

    @Override
    public Optional<BiChartVersion> findPreparedVersion(Long appId,Long chartId,
            io.saasforge.metadata.installation.NativeInstallationReference installation) {
        var versionId=versionMapper.findPreparedVersionId(appId(appId),id(chartId,"chartId"),installation.installationId(),
                installation.planRevision(),installation.materialDigest());
        return versionId==null?Optional.empty():load(appId,versionId,BiVersionStatus.SEALED,false);
    }

    @Override
    public Optional<BiChartVersion> findInstalledAggregate(Long appId,Long installationId,Long versionId) {
        return findInstalledContent(appId,installationId,versionId).flatMap(ignored -> load(appId,versionId,BiVersionStatus.SEALED,false));
    }

    @Override
    public Optional<io.saasforge.bi.application.release.BiPortableContent.Chart> findInstalledContent(Long appId,Long installationId,Long versionId) {
        return Optional.ofNullable(versionMapper.findContent(appId(appId),id(installationId,"installationId"),id(versionId,"versionId")))
                .map(converter::installationContent);
    }

    @Override
    public void insertSealedAggregate(BiChartVersion version,io.saasforge.bi.application.release.BiPortableContent.Chart content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,Long actorId,Instant sealedAt) {
        transactionGuard.requireActive();
        if (version.status()!=BiVersionStatus.SEALED || !version.audit().createdBy().equals(actorId)
                || !version.audit().updatedAt().equals(sealedAt)) throw new IllegalArgumentException("invalid Chart installation seal");
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Chart",version.chartId(),"insert native candidate");
        insertChildren(version);
        if (versionMapper.insertSeal(version.appId(),installation.installationId(),version.chartId(),version.versionId(),
                installation.planRevision(),installation.materialDigest(),converter.installationContent(content),actorId,sealedAt)!=1)
            throw new BiRepositoryConflictException("Chart",version.chartId(),"insert native seal");
    }
    @Override
    public boolean publishNative(BiChartVersion version,BiChart target,Long previousVersionId,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status()!=BiVersionStatus.PUBLISHED || !version.appId().equals(target.appId()) || !version.chartId().equals(target.id())
                || !version.versionId().equals(target.currentPublishedVersionId()) || !version.audit().publishedBy().equals(target.updatedBy())
                || !version.audit().updatedAt().equals(target.updatedAt())) throw new IllegalArgumentException("invalid Chart publication state");
        var parent=lock(target.appId(),target.id()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || !Objects.equals(parent.currentPublishedVersionId(),previousVersionId)
                || parent.updatedAt().isAfter(target.updatedAt())) return false;
        if (target.versionNo()!=expectedParentVersionNo+1) throw new IllegalArgumentException("invalid Chart publication revision");
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Chart",target.id(),"insert published version");
        insertChildren(version);
        if (!switchNativeHead(target,previousVersionId,expectedParentVersionNo)) throw new BiRepositoryConflictException("Chart",target.id(),"switch native head");
        if (previousVersionId!=null && versionMapper.update(null,new UpdateWrapper<BiChartVersionEntity>()
                .set("status","ARCHIVED").set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at",version.audit().updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id",target.appId()).eq("chart_id",target.id()).eq("id",previousVersionId).eq("status","PUBLISHED")
                .le("updated_at",version.audit().updatedAt()))!=1) throw new BiRepositoryConflictException("Chart",target.id(),"archive predecessor");
        return true;
    }

    @Override
    public boolean insertPinned(BiChartVersion version,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status()!=BiVersionStatus.ARCHIVED) throw new IllegalArgumentException("pinned Chart must be ARCHIVED");
        var parent=lock(version.appId(),version.chartId()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || parent.updatedAt().isAfter(version.audit().updatedAt())) return false;
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Chart",version.chartId(),"insert pinned version");
        insertChildren(version);
        return true;
    }

    @Override
    public boolean restoreNative(BiChart target,BiChartVersion archivedCurrent,BiChartVersion restoredPrevious,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (target.versionNo()!=expectedParentVersionNo+1 || !Objects.equals(target.currentPublishedVersionId(),restoredPrevious==null?null:restoredPrevious.versionId()))
            throw new IllegalArgumentException("invalid Chart restoration state");
        Long departingId=archivedCurrent==null?null:archivedCurrent.versionId();
        var parent=lock(target.appId(),target.id()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || !Objects.equals(parent.currentPublishedVersionId(),departingId)
                || parent.updatedAt().isAfter(target.updatedAt())) return false;
        if (!switchNativeHead(target,departingId,expectedParentVersionNo)) throw new BiRepositoryConflictException("Chart",target.id(),"restore native head");
        boolean sameVersion=archivedCurrent!=null && restoredPrevious!=null && archivedCurrent.versionId().equals(restoredPrevious.versionId());
        if (!sameVersion) {
            if (archivedCurrent!=null) restoreStatus(target,archivedCurrent,BiVersionStatus.PUBLISHED);
            if (restoredPrevious!=null) restoreStatus(target,restoredPrevious,BiVersionStatus.ARCHIVED);
        }
        return true;
    }

    @Override
    public boolean withdrawNative(BiChartVersion withdrawn,long expectedVersionNo) {
        transactionGuard.requireActive();
        if (withdrawn.status()!=BiVersionStatus.WITHDRAWN || withdrawn.versionNo()!=expectedVersionNo+1) throw new IllegalArgumentException("invalid Chart withdrawal");
        var parent=lock(withdrawn.appId(),withdrawn.chartId()).orElse(null);
        if (parent==null || withdrawn.versionId().equals(parent.currentPublishedVersionId())) return false;
        return versionMapper.update(null,new UpdateWrapper<BiChartVersionEntity>()
                .set("status","WITHDRAWN").set("updated_by_type", withdrawn.audit().updatedByType().name()).set("updated_by", withdrawn.audit().updatedBy()).set("updated_at",withdrawn.audit().updatedAt()).set("version_no",withdrawn.versionNo())
                .eq("app_id",withdrawn.appId()).eq("chart_id",parent.id()).eq("id",withdrawn.versionId()).eq("status","ARCHIVED")
                .eq("content_digest",withdrawn.contentDigest()).eq("version_no",expectedVersionNo))==1;
    }

    private void restoreStatus(BiChart parent,BiChartVersion version,BiVersionStatus expectedStatus) {
        if (!parent.appId().equals(version.appId()) || !parent.id().equals(version.chartId())
                || (expectedStatus==BiVersionStatus.PUBLISHED && version.status()!=BiVersionStatus.ARCHIVED)
                || (expectedStatus==BiVersionStatus.ARCHIVED && version.status()!=BiVersionStatus.PUBLISHED)) throw new IllegalArgumentException("invalid Chart restored version");
        if (versionMapper.update(null,new UpdateWrapper<BiChartVersionEntity>().set("status",version.status().name())
                .set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at",version.audit().updatedAt()).set("version_no",version.versionNo())
                .eq("app_id",parent.appId()).eq("chart_id",parent.id()).eq("id",version.versionId()).eq("status",expectedStatus.name())
                .eq("content_digest",version.contentDigest()).eq("version_no",version.versionNo()-1))!=1)
            throw new BiRepositoryConflictException("Chart",parent.id(),"restore native version");
    }

    private boolean switchNativeHead(BiChart target,Long expectedVersion,long expectedParentVersionNo) {
        var update=new UpdateWrapper<BiChartEntity>().set("current_published_version_id",target.currentPublishedVersionId()).set("enabled",target.enabled())
                .set("chart_name",target.name()).set("description",target.description()).set("updated_by",target.updatedBy()).set("updated_at",target.updatedAt())
                .setSql("version_no = version_no + 1").eq("app_id",target.appId()).eq("id",target.id()).eq("version_no",expectedParentVersionNo).le("updated_at",target.updatedAt());
        if (expectedVersion==null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id",expectedVersion);
        return chartMapper.update(null,update)==1;
    }

    @Override
    public List<BiChartVersion> pageVersions(Long appId, Long resourceId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        return BiLiveMapper.list(versionMapper, new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("chart_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED").orderByDesc("revision_no", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> findPinnedAggregate(appId, row.getId()).orElseThrow()).toList();
    }

    @Override
    public long countVersions(Long appId, Long resourceId) {
        return versionMapper.selectCount(new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("chart_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED"));
    }


    private static final String JSONB_HANDLER =
            "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler";

    private final BiChartMapper chartMapper;
    private final BiChartVersionMapper versionMapper;
    private final BiChartDimensionBindingMapper dimensionMapper;
    private final BiChartMetricBindingMapper metricMapper;
    private final BiChartEntityConverter converter;
    private final BiRepositoryTransactionGuard transactionGuard;
    private final NativeMetadataContentCache contentCache;

    public MybatisBiChartRepository(
            BiChartMapper chartMapper,
            BiChartVersionMapper versionMapper,
            BiChartDimensionBindingMapper dimensionMapper,
            BiChartMetricBindingMapper metricMapper,
            BiChartEntityConverter converter,
            DataSource dataSource
    ) {
        this(chartMapper, versionMapper, dimensionMapper, metricMapper, converter, dataSource, null);
    }

    public MybatisBiChartRepository(
            BiChartMapper chartMapper,
            BiChartVersionMapper versionMapper,
            BiChartDimensionBindingMapper dimensionMapper,
            BiChartMetricBindingMapper metricMapper,
            BiChartEntityConverter converter,
            DataSource dataSource,
            NativeMetadataContentCache contentCache
    ) {
        this.contentCache = contentCache;
        this.chartMapper = Objects.requireNonNull(chartMapper, "chartMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.dimensionMapper = Objects.requireNonNull(dimensionMapper, "dimensionMapper");
        this.metricMapper = Objects.requireNonNull(metricMapper, "metricMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.transactionGuard = new BiRepositoryTransactionGuard(dataSource);
    }

    @Override
    public Optional<BiChart> find(Long appId, Long chartId) {
        return Optional.ofNullable(BiLiveMapper.one(chartMapper, new QueryWrapper<BiChartEntity>()
                        .eq("app_id", appId(appId)).eq("id", id(chartId, "chartId"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiChart> lock(Long appId, Long chartId) {
        transactionGuard.requireActive();
        return Optional.ofNullable(BiLiveMapper.one(chartMapper, new QueryWrapper<BiChartEntity>()
                        .eq("app_id", appId(appId)).eq("id", id(chartId, "chartId"))
                        .last("for update")))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiChart> findByCode(Long appId, String chartCode) {
        return Optional.ofNullable(BiLiveMapper.one(chartMapper, new QueryWrapper<BiChartEntity>()
                        .eq("app_id", appId(appId)).eq("chart_code",
                                BiRepositoryArguments.requireText(chartCode, "chartCode"))))
                .map(converter::toDomain);
    }

    @Override
    public long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus) {
        return chartMapper.selectCount(pageQuery(appId, keyword, enabled, versionStatus));
    }

    @Override
    public List<BiChart> list(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus,
            int offset, int limit
    ) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiChartEntity> query = pageQuery(appId, keyword, enabled, versionStatus);
        query.orderByAsc("chart_code", "id").last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(chartMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiChartVersion> findCurrentPublishedAggregate(Long appId, Long chartId) {
        BiChart stable = find(appId, chartId).orElse(null);
        return stable == null || stable.currentPublishedVersionId() == null ? Optional.empty()
                : load(appId, stable.currentPublishedVersionId(), BiVersionStatus.PUBLISHED, false);
    }

    @Override
    public Optional<BiChartVersion> findDraftAggregate(Long appId, Long chartId) {
        BiChartVersionEntity parent = BiLiveMapper.one(versionMapper,
                new QueryWrapper<BiChartVersionEntity>()
                        .eq("app_id", appId(appId))
                        .eq("chart_id", id(chartId, "chartId"))
                        .eq("status", BiVersionStatus.DRAFT.name()));
        return parent == null ? Optional.empty() : load(
                appId, parent.getId(), BiVersionStatus.DRAFT, false);
    }

    @Override
    public Optional<BiChartVersion> lockDraftAggregate(Long appId, Long versionId) {
        transactionGuard.requireActive();
        return load(appId, versionId, BiVersionStatus.DRAFT, true);
    }

    @Override
    public Optional<BiChartVersion> findPinnedAggregate(Long appId, Long versionId) {
        return load(appId, versionId, null, false);
    }

    @Override
    public void insert(BiChart chart) {
        chartMapper.insert(converter.toEntity(Objects.requireNonNull(chart, "chart")));
    }

    @Override
    public boolean updateChartMetadata(
            Long appId, Long chartId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        return chartMapper.update(null, new UpdateWrapper<BiChartEntity>()
                .set("chart_name", BiRepositoryArguments.requireText(name, "name"))
                .set("description", description).set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(chartId, "chartId"))
                .le("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean updateChartEnabled(
            Long appId, Long chartId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        return chartMapper.update(null, new UpdateWrapper<BiChartEntity>()
                .set("enabled", enabled).set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(chartId, "chartId"))
                .le("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public void insertDraftAggregate(BiChartVersion draft) {
        requireDraft(draft);
        versionMapper.insert(converter.toEntity(draft));
        insertChildren(draft);
    }

    @Override
    public boolean replaceDraftAggregate(BiChartVersion draft, long expectedVersionNo) {
        requireDraft(draft);
        BiChartVersionEntity entity = converter.toEntity(draft);
        BiChartVersionEntity current = BiLiveMapper.one(versionMapper, new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(draft.appId()))
                .eq("id", id(draft.versionId(), "versionId"))
                .eq("chart_id", id(draft.chartId(), "chartId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .le("updated_at", entity.getUpdatedAt())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))
                .last("for update"));
        if (current == null) {
            return false;
        }
        deleteChildren(draft.appId(), draft.versionId());
        int updated = versionMapper.update(null, new UpdateWrapper<BiChartVersionEntity>()
                .set("dataset_version_id", entity.getDatasetVersionId())
                .set("chart_type", entity.getChartType())
                .set("sort_payload", entity.getSortPayload(), JSONB_HANDLER)
                .set("top_n", entity.getTopN())
                .set("style_payload", entity.getStylePayload(), JSONB_HANDLER)
                .set("content_digest", entity.getContentDigest()).set("validation_status", null)
                .set("validated_digest", null).set("validation_summary_payload", null)
                .set("validated_at", null).set("updated_by_type", entity.getUpdatedByType()).set("updated_by", entity.getUpdatedBy()).set("updated_at", entity.getUpdatedAt())
                .setSql("version_no = version_no + 1").eq("app_id", appId(draft.appId()))
                .eq("id", id(draft.versionId(), "versionId"))
                .eq("chart_id", id(draft.chartId(), "chartId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .le("updated_at", entity.getUpdatedAt())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo)));
        if (updated != 1) {
            throw new BiRepositoryConflictException(
                    "Chart", draft.chartId(), "replace draft aggregate");
        }
        insertChildren(draft);
        return true;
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
        Instant normalized = BiRepositoryArguments.requireInstant(updatedAt, "updatedAt");
        if (normalized.isBefore(validation.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        BiChartVersionEntity values = new BiChartVersionEntity();
        converter.writeValidation(values, validation);
        return versionMapper.update(null, new UpdateWrapper<BiChartVersionEntity>()
                .set("validation_status", values.getValidationStatus())
                .set("validated_digest", validation.validatedDigest())
                .set("validation_summary_payload", values.getValidationSummaryPayload(),
                        JSONB_HANDLER)
                .set("validated_at", validation.validatedAt())
                .set("updated_by_type", "SYS_USER").set("updated_by", id(actorId, "actorId"))
                .set("updated_at", normalized)
                .setSql("version_no = version_no + 1")
                .eq("app_id", appId(appId))
                .eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("content_digest", validation.validatedDigest())
                .le("created_at", validation.validatedAt())
                .le("updated_at", normalized)
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean discardDraft(Long appId, Long versionId, long expectedVersionNo) {
        transactionGuard.requireActive();
        QueryWrapper<BiChartVersionEntity> exactDraft = new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))
                .last("for update");
        if (BiLiveMapper.one(versionMapper, exactDraft) == null) {
            return false;
        }
        deleteChildren(appId, versionId);
        return versionMapper.delete(new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("version_no", expectedVersionNo)) == 1;
    }

    @Override
    public boolean publish(
            Long appId, Long chartId, BiChartVersion published,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        transactionGuard.requireActive();
        requirePublished(published, appId, chartId);
        UpdateWrapper<BiChartEntity> stable = new UpdateWrapper<BiChartEntity>()
                .set("current_published_version_id", published.versionId())
                .set("updated_by", published.audit().publishedBy())
                .set("updated_at", published.audit().publishedAt())
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(chartId, "chartId"))
                .le("updated_at", published.audit().updatedAt())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedResourceVersionNo));
        if (priorPublishedVersionId == null) {
            stable.isNull("current_published_version_id");
        } else {
            stable.eq("current_published_version_id", priorPublishedVersionId);
        }
        if (chartMapper.update(null, stable) != 1) {
            return false;
        }
        if (versionMapper.update(null, new UpdateWrapper<BiChartVersionEntity>()
                .set("status", BiVersionStatus.PUBLISHED.name())
                .set("published_by", published.audit().publishedBy())
                .set("published_at", published.audit().publishedAt())
                .set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt())
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("chart_id", id(chartId, "chartId"))
                .eq("id", id(published.versionId(), "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("content_digest", published.contentDigest()).eq("validation_status", "VALID")
                .eq("validated_digest", published.contentDigest())
                .le("updated_at", published.audit().updatedAt())
                .eq("version_no", published.versionNo())) != 1) {
            throw new BiRepositoryConflictException(
                    "Chart", chartId, "promote validated draft");
        }
        if (priorPublishedVersionId != null && versionMapper.update(null,
                new UpdateWrapper<BiChartVersionEntity>()
                        .set("status", BiVersionStatus.ARCHIVED.name())
                        .set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt())
                        .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                        .eq("chart_id", id(chartId, "chartId"))
                        .eq("id", id(priorPublishedVersionId, "priorPublishedVersionId"))
                        .le("updated_at", published.audit().updatedAt())
                        .eq("status", BiVersionStatus.PUBLISHED.name())) != 1) {
            throw new BiRepositoryConflictException(
                    "Chart", chartId, "archive prior published version");
        }
        return true;
    }

    private QueryWrapper<BiChartEntity> pageQuery(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus
    ) {
        QueryWrapper<BiChartEntity> query = new QueryWrapper<BiChartEntity>()
                .eq("app_id", appId(appId));
        String normalized = BiRepositoryArguments.keyword(keyword);
        if (normalized != null) {
            query.and(part -> part.apply("lower(chart_code) like {0}", "%" + normalized + "%")
                    .or().apply("lower(chart_name) like {0}", "%" + normalized + "%"));
        }
        if (enabled != null) {
            query.eq("enabled", enabled);
        }
        if (versionStatus != null) {
            query.exists("select 1 from bi_chart_version v where v.app_id = bi_chart.app_id "
                    + "and v.chart_id = bi_chart.id and v.status = {0}", versionStatus.name());
        }
        return query;
    }

    private Optional<BiChartVersion> load(Long appId, Long versionId, BiVersionStatus status, boolean lock) {
        if (contentCache == null || lock) return loadDirect(appId, versionId, status, lock);
        var row = contentCache.read(BiNativeMetadataDefinitions.BI_CHART, CacheDataScope.app(appId(appId)),
                () -> loadBodyDirect(appId, versionId, status),
                () -> versionMapper.selectDescriptor(appId(appId), id(versionId, "versionId"), status == null ? null : status.name()),
                this::exactBodies);
        return Optional.ofNullable(row).map(converter::toCachedDomain);
    }

    private BiChartVersionEntity loadBodyDirect(Long appId, Long versionId, BiVersionStatus status) {
        var domain = loadDirect(appId, versionId, status, false).orElse(null);
        if (domain == null) return null;
        var row = converter.toEntity(domain);
        row.setChildrenPayload(converter.childrenPayload(domain));
        return row;
    }

    private List<BiChartVersionEntity> directRows(Long appId, List<Long> ids) {
        return composeBodies(BiLiveMapper.list(versionMapper, new QueryWrapper<BiChartVersionEntity>().eq("app_id", appId).in("id", ids)), null);
    }

    private List<BiChartVersionEntity> exactBodies(List<io.saasforge.metadatachange.core.MetadataContentReference> references) {
        return composeBodies(versionMapper.selectExactBodies(references), references);
    }

    private List<BiChartVersionEntity> composeBodies(List<BiChartVersionEntity> parents,
            List<io.saasforge.metadatachange.core.MetadataContentReference> references) {
        if (parents.isEmpty()) return List.of();
        Long app = parents.getFirst().getAppId();
        var ids = parents.stream().map(BiChartVersionEntity::getId).toList();
        var dimensions = BiLiveMapper.list(dimensionMapper, new QueryWrapper<BiChartDimensionBindingEntity>().eq("app_id", app).in("chart_version_id", ids));
        var metrics = BiLiveMapper.list(metricMapper, new QueryWrapper<BiChartMetricBindingEntity>().eq("app_id", app).in("chart_version_id", ids));
        // Re-read authoritative revision after all child queries: a concurrent replacement cannot fill an old key.
        var confirmed = (references == null ? parents : versionMapper.selectExactDescriptors(references)).stream().collect(java.util.stream.Collectors.toMap(BiChartVersionEntity::getId, row -> row));
        var result = new java.util.ArrayList<BiChartVersionEntity>();
        for (var parent : parents) {
            var verified = confirmed.get(parent.getId());
            if (verified == null || verified.getVersionNo() != parent.getVersionNo()
                    || !Objects.equals(verified.getContentDigest(), parent.getContentDigest())) continue;
            var domain = converter.toDomain(parent, dimensions.stream().filter(child -> child.getChartVersionId().equals(parent.getId())).toList(), metrics.stream().filter(child -> child.getChartVersionId().equals(parent.getId())).toList());
            parent.setChildrenPayload(converter.childrenPayload(domain));
            result.add(parent);
        }
        return List.copyOf(result);
    }

    private Optional<BiChartVersion> loadDirect(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        QueryWrapper<BiChartVersionEntity> query = new QueryWrapper<BiChartVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"));
        if (status != null) {
            query.eq("status", status.name());
        }
        if (lock) {
            query.last("for update");
        }
        BiChartVersionEntity parent = BiLiveMapper.one(versionMapper, query);
        if (parent == null) {
            return Optional.empty();
        }
        List<BiChartDimensionBindingEntity> dimensions = BiLiveMapper.list(dimensionMapper,
                new QueryWrapper<BiChartDimensionBindingEntity>()
                        .eq("app_id", appId(appId)).eq("chart_version_id", versionId)
                        .orderByAsc("order_no", "id"));
        List<BiChartMetricBindingEntity> metrics = BiLiveMapper.list(metricMapper,
                new QueryWrapper<BiChartMetricBindingEntity>()
                        .eq("app_id", appId(appId)).eq("chart_version_id", versionId)
                        .orderByAsc("order_no", "id"));
        return Optional.of(converter.toDomain(parent, dimensions, metrics));
    }

    private void insertChildren(BiChartVersion version) {
        converter.toDimensionEntities(version).forEach(dimensionMapper::insert);
        converter.toMetricEntities(version).forEach(metricMapper::insert);
    }

    private void deleteChildren(Long appId, Long versionId) {
        dimensionMapper.delete(new QueryWrapper<BiChartDimensionBindingEntity>()
                .eq("app_id", appId(appId)).eq("chart_version_id", id(versionId, "versionId")));
        metricMapper.delete(new QueryWrapper<BiChartMetricBindingEntity>()
                .eq("app_id", appId(appId)).eq("chart_version_id", id(versionId, "versionId")));
    }

    private static void requireDraft(BiChartVersion draft) {
        Objects.requireNonNull(draft, "draft");
        if (draft.status() != BiVersionStatus.DRAFT) {
            throw new IllegalArgumentException("draft status is required");
        }
    }

    private static void requirePublished(BiChartVersion published, Long appId, Long chartId) {
        Objects.requireNonNull(published, "published");
        if (published.status() != BiVersionStatus.PUBLISHED
                || !published.appId().equals(appId(appId))
                || !published.chartId().equals(id(chartId, "chartId"))) {
            throw new IllegalArgumentException("published Chart identity/status mismatch");
        }
    }

    private static Long appId(Long value) {
        return BiRepositoryArguments.requireId(value, "appId");
    }

    private static Long id(Long value, String field) {
        return BiRepositoryArguments.requireId(value, field);
    }
}
