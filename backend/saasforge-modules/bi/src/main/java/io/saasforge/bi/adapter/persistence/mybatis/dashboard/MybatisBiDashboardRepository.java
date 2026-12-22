package io.saasforge.bi.adapter.persistence.mybatis.dashboard;

import io.saasforge.bi.adapter.persistence.mapper.BiLiveMapper;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryArguments;
import io.saasforge.bi.adapter.persistence.mybatis.BiRepositoryTransactionGuard;
import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionEntity;
import io.saasforge.bi.adapter.persistence.mybatis.chart.BiChartVersionMapper;
import io.saasforge.bi.application.port.BiDashboardRepository;
import io.saasforge.bi.domain.dashboard.BiDashboard;
import io.saasforge.bi.domain.dashboard.BiDashboardVersion;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionStatus;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.bi.adapter.persistence.mybatis.BiNativeMetadataDefinitions;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

public final class MybatisBiDashboardRepository implements BiDashboardRepository {
    @Override
    public List<BiDashboardVersion> findPinnedAggregates(Long appId, List<Long> versionIds) {
        Long app = appId(appId);
        var ids = Objects.requireNonNull(versionIds, "versionIds").stream().map(value -> id(value, "versionId")).distinct().toList();
        if (ids.isEmpty()) return List.of();
        java.util.function.Supplier<List<BiDashboardVersionEntity>> direct = () -> directRows(appId, ids);
        var rows = contentCache == null ? direct.get() : contentCache.readAll(BiNativeMetadataDefinitions.BI_DASHBOARD,
                CacheDataScope.app(app), direct, () -> versionMapper.selectDescriptors(app, ids), this::exactBodies);
        return rows.stream().map(converter::toCachedDomain).toList();
    }

    @Override
    public Optional<BiDashboardVersion> findVersionByRevision(Long appId, Long resourceId, int revisionNo) {
        if (revisionNo <= 0) {
            throw new IllegalArgumentException("revisionNo must be positive");
        }
        var entity = BiLiveMapper.one(versionMapper, new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_id", id(resourceId, "resourceId"))
                .eq("revision_no", revisionNo));
        return entity == null ? Optional.empty() : findPinnedAggregate(appId, entity.getId());
    }

    @Override
    public void lockAppDefaults(Long appId) {
        transactionGuard.requireActive();
        versionMapper.lockAppDefaults(appId(appId));
    }

    @Override
    public Optional<BiDashboard> findDefault(Long appId) {
        return Optional.ofNullable(BiLiveMapper.one(dashboardMapper, new QueryWrapper<BiDashboardEntity>().eq("app_id",appId(appId)).eq("is_default",true)))
                .map(converter::toDomain);
    }

    private void requireDefaultAvailable(BiDashboard target) {
        lockAppDefaults(target.appId());
        if (target.isDefault() && findDefault(target.appId()).filter(value -> !value.id().equals(target.id())).isPresent())
            throw new IllegalStateException("BI_INSTALLATION_DEFAULT_CONFLICT");
    }

    @Override
    public boolean publishNative(BiDashboardVersion version,BiDashboard target,Long previousVersionId,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        requireDefaultAvailable(target);
        if (version.status()!=BiVersionStatus.PUBLISHED || !version.appId().equals(target.appId()) || !version.dashboardId().equals(target.id())
                || !version.versionId().equals(target.currentPublishedVersionId()) || !version.audit().publishedBy().equals(target.updatedBy())
                || !version.audit().updatedAt().equals(target.updatedAt())) throw new IllegalArgumentException("invalid Dashboard publication state");
        var parent=lock(target.appId(),target.id()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || !Objects.equals(parent.currentPublishedVersionId(),previousVersionId)
                || parent.updatedAt().isAfter(target.updatedAt())) return false;
        if (target.versionNo()!=expectedParentVersionNo+1) throw new IllegalArgumentException("invalid Dashboard publication revision");
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Dashboard",target.id(),"insert published version");
        insertChildren(version);
        if (!switchNativeHead(target,previousVersionId,expectedParentVersionNo)) throw new BiRepositoryConflictException("Dashboard",target.id(),"switch native head");
        if (previousVersionId!=null && versionMapper.update(null,new UpdateWrapper<BiDashboardVersionEntity>()
                .set("status","ARCHIVED").set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at",version.audit().updatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id",target.appId()).eq("dashboard_id",target.id()).eq("id",previousVersionId).eq("status","PUBLISHED")
                .le("updated_at",version.audit().updatedAt()))!=1) throw new BiRepositoryConflictException("Dashboard",target.id(),"archive predecessor");
        return true;
    }

    @Override
    public boolean insertPinned(BiDashboardVersion version,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        if (version.status()!=BiVersionStatus.ARCHIVED) throw new IllegalArgumentException("pinned Dashboard must be ARCHIVED");
        var parent=lock(version.appId(),version.dashboardId()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || parent.updatedAt().isAfter(version.audit().updatedAt())) return false;
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Dashboard",version.dashboardId(),"insert pinned version");
        insertChildren(version);
        return true;
    }

    @Override
    public boolean restoreNative(BiDashboard target,BiDashboardVersion archivedCurrent,BiDashboardVersion restoredPrevious,long expectedParentVersionNo) {
        transactionGuard.requireActive();
        requireDefaultAvailable(target);
        if (target.versionNo()!=expectedParentVersionNo+1 || !Objects.equals(target.currentPublishedVersionId(),restoredPrevious==null?null:restoredPrevious.versionId()))
            throw new IllegalArgumentException("invalid Dashboard restoration state");
        Long departingId=archivedCurrent==null?null:archivedCurrent.versionId();
        var parent=lock(target.appId(),target.id()).orElse(null);
        if (parent==null || parent.versionNo()!=expectedParentVersionNo || !Objects.equals(parent.currentPublishedVersionId(),departingId)
                || parent.updatedAt().isAfter(target.updatedAt())) return false;
        if (!switchNativeHead(target,departingId,expectedParentVersionNo)) throw new BiRepositoryConflictException("Dashboard",target.id(),"restore native head");
        boolean sameVersion=archivedCurrent!=null && restoredPrevious!=null && archivedCurrent.versionId().equals(restoredPrevious.versionId());
        if (!sameVersion) {
            if (archivedCurrent!=null) restoreStatus(target,archivedCurrent,BiVersionStatus.PUBLISHED);
            if (restoredPrevious!=null) restoreStatus(target,restoredPrevious,BiVersionStatus.ARCHIVED);
        }
        return true;
    }

    @Override
    public boolean withdrawNative(BiDashboardVersion withdrawn,long expectedVersionNo) {
        transactionGuard.requireActive();
        if (withdrawn.status()!=BiVersionStatus.WITHDRAWN || withdrawn.versionNo()!=expectedVersionNo+1) throw new IllegalArgumentException("invalid Dashboard withdrawal");
        var parent=lock(withdrawn.appId(),withdrawn.dashboardId()).orElse(null);
        if (parent==null || withdrawn.versionId().equals(parent.currentPublishedVersionId())) return false;
        return versionMapper.update(null,new UpdateWrapper<BiDashboardVersionEntity>()
                .set("status","WITHDRAWN").set("updated_by_type", withdrawn.audit().updatedByType().name()).set("updated_by", withdrawn.audit().updatedBy()).set("updated_at",withdrawn.audit().updatedAt()).set("version_no",withdrawn.versionNo())
                .eq("app_id",withdrawn.appId()).eq("dashboard_id",parent.id()).eq("id",withdrawn.versionId()).eq("status","ARCHIVED")
                .eq("content_digest",withdrawn.contentDigest()).eq("version_no",expectedVersionNo))==1;
    }

    private void restoreStatus(BiDashboard parent,BiDashboardVersion version,BiVersionStatus expectedStatus) {
        if (!parent.appId().equals(version.appId()) || !parent.id().equals(version.dashboardId())
                || (expectedStatus==BiVersionStatus.PUBLISHED && version.status()!=BiVersionStatus.ARCHIVED)
                || (expectedStatus==BiVersionStatus.ARCHIVED && version.status()!=BiVersionStatus.PUBLISHED)) throw new IllegalArgumentException("invalid Dashboard restored version");
        if (versionMapper.update(null,new UpdateWrapper<BiDashboardVersionEntity>().set("status",version.status().name())
                .set("updated_by_type", version.audit().updatedByType().name()).set("updated_by", version.audit().updatedBy()).set("updated_at",version.audit().updatedAt()).set("version_no",version.versionNo())
                .eq("app_id",parent.appId()).eq("dashboard_id",parent.id()).eq("id",version.versionId()).eq("status",expectedStatus.name())
                .eq("content_digest",version.contentDigest()).eq("version_no",version.versionNo()-1))!=1)
            throw new BiRepositoryConflictException("Dashboard",parent.id(),"restore native version");
    }

    private boolean switchNativeHead(BiDashboard target,Long expectedVersion,long expectedParentVersionNo) {
        var update=new UpdateWrapper<BiDashboardEntity>().set("current_published_version_id",target.currentPublishedVersionId()).set("enabled",target.enabled())
                .set("is_default",target.isDefault()).set("display_order",target.displayOrder()).set("dashboard_name",target.name()).set("description",target.description()).set("updated_by",target.updatedBy()).set("updated_at",target.updatedAt())
                .setSql("version_no = version_no + 1").eq("app_id",target.appId()).eq("id",target.id()).eq("version_no",expectedParentVersionNo).le("updated_at",target.updatedAt());
        if (expectedVersion==null) update.isNull("current_published_version_id");
        else update.eq("current_published_version_id",expectedVersion);
        return dashboardMapper.update(null,update)==1;
    }


    @Override
    public int nextRevisionNo(Long appId,Long dashboardId) {
        return versionMapper.nextRevisionNo(appId(appId),id(dashboardId,"dashboardId"));
    }

    @Override
    public Optional<BiDashboardVersion> findPreparedVersion(Long appId,Long dashboardId,
            io.saasforge.metadata.installation.NativeInstallationReference installation) {
        var versionId=versionMapper.findPreparedVersionId(appId(appId),id(dashboardId,"dashboardId"),installation.installationId(),
                installation.planRevision(),installation.materialDigest());
        return versionId==null?Optional.empty():load(appId,versionId,BiVersionStatus.SEALED,false);
    }

    @Override
    public Optional<BiDashboardVersion> findInstalledAggregate(Long appId,Long installationId,Long versionId) {
        return findInstalledContent(appId,installationId,versionId).flatMap(ignored -> load(appId,versionId,BiVersionStatus.SEALED,false));
    }

    @Override
    public Optional<io.saasforge.bi.application.release.BiPortableContent.Dashboard> findInstalledContent(Long appId,Long installationId,Long versionId) {
        return Optional.ofNullable(versionMapper.findContent(appId(appId),id(installationId,"installationId"),id(versionId,"versionId")))
                .map(converter::installationContent);
    }

    @Override
    public void insertSealedAggregate(BiDashboardVersion version,io.saasforge.bi.application.release.BiPortableContent.Dashboard content,
            io.saasforge.metadata.installation.NativeInstallationReference installation,Long actorId,Instant sealedAt) {
        transactionGuard.requireActive();
        if (version.status()!=BiVersionStatus.SEALED || !version.audit().createdBy().equals(actorId)
                || !version.audit().updatedAt().equals(sealedAt)) throw new IllegalArgumentException("invalid Dashboard installation seal");
        if (versionMapper.insert(converter.toEntity(version))!=1) throw new BiRepositoryConflictException("Dashboard",version.dashboardId(),"insert native candidate");
        insertChildren(version);
        if (versionMapper.insertSeal(version.appId(),installation.installationId(),version.dashboardId(),version.versionId(),
                installation.planRevision(),installation.materialDigest(),converter.installationContent(content),actorId,sealedAt)!=1)
            throw new BiRepositoryConflictException("Dashboard",version.dashboardId(),"insert native seal");
    }

    @Override
    public List<BiDashboardVersion> pageVersions(Long appId, Long resourceId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        return BiLiveMapper.list(versionMapper, new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED").orderByDesc("revision_no", "id")
                .last("limit " + limit + " offset " + offset)).stream()
                .map(row -> findPinnedAggregate(appId, row.getId()).orElseThrow()).toList();
    }

    @Override
    public long countVersions(Long appId, Long resourceId) {
        return versionMapper.selectCount(new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_id", id(resourceId, "resourceId"))
                .ne("status", "SEALED"));
    }


    private static final String JSONB_HANDLER =
            "typeHandler=io.saasforge.common.persistence.mybatis.JsonbStringTypeHandler";

    private final BiDashboardMapper dashboardMapper;
    private final BiDashboardVersionMapper versionMapper;
    private final BiDashboardWidgetMapper widgetMapper;
    private final BiDashboardFilterMapper filterMapper;
    private final BiDashboardFilterBindingMapper bindingMapper;
    private final BiChartVersionMapper chartVersionMapper;
    private final BiDashboardEntityConverter converter;
    private final BiRepositoryTransactionGuard transactionGuard;
    private final NativeMetadataContentCache contentCache;

    public MybatisBiDashboardRepository(
            BiDashboardMapper dashboardMapper,
            BiDashboardVersionMapper versionMapper,
            BiDashboardWidgetMapper widgetMapper,
            BiDashboardFilterMapper filterMapper,
            BiDashboardFilterBindingMapper bindingMapper,
            BiChartVersionMapper chartVersionMapper,
            BiDashboardEntityConverter converter,
            DataSource dataSource
    ) {
        this(dashboardMapper, versionMapper, widgetMapper, filterMapper, bindingMapper, chartVersionMapper, converter, dataSource, null);
    }

    public MybatisBiDashboardRepository(
            BiDashboardMapper dashboardMapper,
            BiDashboardVersionMapper versionMapper,
            BiDashboardWidgetMapper widgetMapper,
            BiDashboardFilterMapper filterMapper,
            BiDashboardFilterBindingMapper bindingMapper,
            BiChartVersionMapper chartVersionMapper,
            BiDashboardEntityConverter converter,
            DataSource dataSource,
            NativeMetadataContentCache contentCache
    ) {
        this.contentCache = contentCache;
        this.dashboardMapper = Objects.requireNonNull(dashboardMapper, "dashboardMapper");
        this.versionMapper = Objects.requireNonNull(versionMapper, "versionMapper");
        this.widgetMapper = Objects.requireNonNull(widgetMapper, "widgetMapper");
        this.filterMapper = Objects.requireNonNull(filterMapper, "filterMapper");
        this.bindingMapper = Objects.requireNonNull(bindingMapper, "bindingMapper");
        this.chartVersionMapper = Objects.requireNonNull(chartVersionMapper, "chartVersionMapper");
        this.converter = Objects.requireNonNull(converter, "converter");
        this.transactionGuard = new BiRepositoryTransactionGuard(dataSource);
    }

    @Override
    public Optional<BiDashboard> find(Long appId, Long dashboardId) {
        return Optional.ofNullable(BiLiveMapper.one(dashboardMapper, new QueryWrapper<BiDashboardEntity>()
                        .eq("app_id", appId(appId)).eq("id", id(dashboardId, "dashboardId"))))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiDashboard> lock(Long appId, Long dashboardId) {
        transactionGuard.requireActive();
        return Optional.ofNullable(BiLiveMapper.one(dashboardMapper, new QueryWrapper<BiDashboardEntity>()
                        .eq("app_id", appId(appId))
                        .eq("id", id(dashboardId, "dashboardId"))
                        .last("for update")))
                .map(converter::toDomain);
    }

    @Override
    public Optional<BiDashboard> findByCode(Long appId, String dashboardCode) {
        return Optional.ofNullable(BiLiveMapper.one(dashboardMapper, new QueryWrapper<BiDashboardEntity>()
                        .eq("app_id", appId(appId)).eq("dashboard_code",
                                BiRepositoryArguments.requireText(dashboardCode, "dashboardCode"))))
                .map(converter::toDomain);
    }

    @Override
    public long count(Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus) {
        return dashboardMapper.selectCount(pageQuery(appId, keyword, enabled, versionStatus));
    }

    @Override
    public List<BiDashboard> list(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus,
            int offset, int limit
    ) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiDashboardEntity> query = pageQuery(appId, keyword, enabled, versionStatus);
        query.orderByAsc("dashboard_code", "id").last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(dashboardMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public long countVisiblePublished(Long appId) {
        return dashboardMapper.selectCount(visibleQuery(appId));
    }

    @Override
    public List<BiDashboard> listVisiblePublished(Long appId, int offset, int limit) {
        BiRepositoryArguments.requirePage(offset, limit);
        QueryWrapper<BiDashboardEntity> query = visibleQuery(appId);
        query.orderByDesc("is_default").orderByAsc("display_order")
                .orderByAsc("dashboard_name", "dashboard_code", "id")
                .last("limit " + limit + " offset " + offset);
        return BiLiveMapper.list(dashboardMapper, query).stream().map(converter::toDomain).toList();
    }

    @Override
    public Optional<BiDashboardVersion> findCurrentPublishedAggregate(
            Long appId, Long dashboardId
    ) {
        BiDashboard stable = find(appId, dashboardId).orElse(null);
        return stable == null || stable.currentPublishedVersionId() == null ? Optional.empty()
                : load(appId, stable.currentPublishedVersionId(), BiVersionStatus.PUBLISHED, false);
    }

    @Override
    public Optional<BiDashboardVersion> findDraftAggregate(Long appId, Long dashboardId) {
        transactionGuard.requireActive();
        BiDashboardVersionEntity parent = BiLiveMapper.one(versionMapper,
                new QueryWrapper<BiDashboardVersionEntity>()
                        .eq("app_id", appId(appId))
                        .eq("dashboard_id", id(dashboardId, "dashboardId"))
                        .eq("status", BiVersionStatus.DRAFT.name()));
        return parent == null ? Optional.empty() : load(
                appId, parent.getId(), BiVersionStatus.DRAFT, false);
    }

    @Override
    public Optional<BiDashboardVersion> lockDraftAggregate(Long appId, Long versionId) {
        return load(appId, versionId, BiVersionStatus.DRAFT, true);
    }

    @Override
    public Optional<BiDashboardVersion> findPinnedAggregate(Long appId, Long versionId) {
        return load(appId, versionId, null, false);
    }

    @Override
    public void insert(BiDashboard dashboard) {
        dashboardMapper.insert(converter.toEntity(Objects.requireNonNull(dashboard, "dashboard")));
    }

    @Override
    public boolean updateDashboardMetadata(
            Long appId, Long dashboardId, String name, String description,
            Long actorId, Instant updatedAt, long expectedVersionNo
    ) {
        return dashboardMapper.update(null, new UpdateWrapper<BiDashboardEntity>()
                .set("dashboard_name", BiRepositoryArguments.requireText(name, "name"))
                .set("description", description).set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(dashboardId, "dashboardId"))
                .le("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))) == 1;
    }

    @Override
    public boolean updateDashboardEnabled(
            Long appId, Long dashboardId, boolean enabled, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        UpdateWrapper<BiDashboardEntity> update = new UpdateWrapper<BiDashboardEntity>()
                .set("enabled", enabled).set("updated_by", id(actorId, "actorId"))
                .set("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(dashboardId, "dashboardId"))
                .le("updated_at", BiRepositoryArguments.requireInstant(updatedAt, "updatedAt"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo));
        if (!enabled) {
            update.set("is_default", false);
        }
        return dashboardMapper.update(null, update) == 1;
    }

    @Override
    public void insertDraftAggregate(BiDashboardVersion draft) {
        requireDraft(draft);
        versionMapper.insert(converter.toEntity(draft));
        insertChildren(draft);
    }

    @Override
    public boolean replaceDraftAggregate(BiDashboardVersion draft, long expectedVersionNo) {
        requireDraft(draft);
        BiDashboardVersionEntity entity = converter.toEntity(draft);
        int updated = versionMapper.update(null, new UpdateWrapper<BiDashboardVersionEntity>()
                .set("title", entity.getTitle()).set("subtitle", entity.getSubtitle())
                .set("description", entity.getDescription())
                .set("view_permission_code", entity.getViewPermissionCode())
                .set("renderer_type", entity.getRendererType())
                .set("renderer_key", entity.getRendererKey())
                .set("renderer_config_payload", entity.getRendererConfigPayload(), JSONB_HANDLER)
                .set("grid_columns", entity.getGridColumns()).set("row_height", entity.getRowHeight())
                .set("grid_gap", entity.getGridGap()).set("content_digest", entity.getContentDigest())
                .set("validation_status", null).set("validated_digest", null)
                .set("validation_summary_payload", null).set("validated_at", null)
                .set("updated_by_type", entity.getUpdatedByType()).set("updated_by", entity.getUpdatedBy()).set("updated_at", entity.getUpdatedAt()).setSql("version_no = version_no + 1")
                .eq("app_id", appId(draft.appId())).eq("id", id(draft.versionId(), "versionId"))
                .eq("dashboard_id", id(draft.dashboardId(), "dashboardId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .le("updated_at", entity.getUpdatedAt())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo)));
        if (updated != 1) {
            return false;
        }
        deleteChildren(draft.appId(), draft.versionId());
        insertChildren(draft);
        return true;
    }

    @Override
    public boolean discardDraft(Long appId, Long versionId, long expectedVersionNo) {
        transactionGuard.requireActive();
        QueryWrapper<BiDashboardVersionEntity> exactDraft = new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedVersionNo))
                .last("for update");
        if (BiLiveMapper.one(versionMapper, exactDraft) == null) {
            return false;
        }
        deleteChildren(appId, versionId);
        return versionMapper.delete(new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name()).eq("version_no", expectedVersionNo)) == 1;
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
        BiDashboardVersionEntity values = new BiDashboardVersionEntity();
        converter.writeValidation(values, validation);
        return versionMapper.update(null, new UpdateWrapper<BiDashboardVersionEntity>()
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
    public boolean publish(
            Long appId, Long dashboardId, BiDashboardVersion published,
            Long priorPublishedVersionId, long expectedResourceVersionNo
    ) {
        transactionGuard.requireActive();
        requirePublished(published, appId, dashboardId);
        UpdateWrapper<BiDashboardEntity> stable = new UpdateWrapper<BiDashboardEntity>()
                .set("current_published_version_id", published.versionId())
                .set("updated_by", published.audit().publishedBy())
                .set("updated_at", published.audit().publishedAt())
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("id", id(dashboardId, "dashboardId"))
                .eq("version_no", BiRepositoryArguments.requireVersion(expectedResourceVersionNo));
        if (priorPublishedVersionId == null) {
            stable.isNull("current_published_version_id");
        } else {
            stable.eq("current_published_version_id", priorPublishedVersionId);
        }
        if (dashboardMapper.update(null, stable) != 1) {
            return false;
        }
        if (versionMapper.update(null, new UpdateWrapper<BiDashboardVersionEntity>()
                .set("status", BiVersionStatus.PUBLISHED.name())
                .set("published_by", published.audit().publishedBy())
                .set("published_at", published.audit().publishedAt())
                .set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt())
                .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                .eq("dashboard_id", id(dashboardId, "dashboardId"))
                .eq("id", id(published.versionId(), "versionId"))
                .eq("status", BiVersionStatus.DRAFT.name())
                .eq("content_digest", published.contentDigest()).eq("validation_status", "VALID")
                .eq("validated_digest", published.contentDigest())
                .eq("version_no", published.versionNo())) != 1) {
            throw new BiRepositoryConflictException(
                    "Dashboard", dashboardId, "promote validated draft");
        }
        if (priorPublishedVersionId != null && versionMapper.update(null,
                new UpdateWrapper<BiDashboardVersionEntity>()
                        .set("status", BiVersionStatus.ARCHIVED.name())
                        .set("updated_by_type", published.audit().updatedByType().name()).set("updated_by", published.audit().updatedBy()).set("updated_at", published.audit().updatedAt())
                        .setSql("version_no = version_no + 1").eq("app_id", appId(appId))
                        .eq("dashboard_id", id(dashboardId, "dashboardId"))
                        .eq("id", id(priorPublishedVersionId, "priorPublishedVersionId"))
                        .eq("status", BiVersionStatus.PUBLISHED.name())) != 1) {
            throw new BiRepositoryConflictException(
                    "Dashboard", dashboardId, "archive prior published version");
        }
        return true;
    }

    @Override
    public boolean updateNavigation(
            Long appId, Long dashboardId, boolean isDefault, int displayOrder, Long actorId,
            Instant updatedAt, long expectedVersionNo
    ) {
        if (displayOrder < 0) {
            throw new IllegalArgumentException("displayOrder must not be negative");
        }
        Long normalizedAppId = appId(appId);
        Long normalizedDashboardId = id(dashboardId, "dashboardId");
        Long normalizedActorId = id(actorId, "actorId");
        Instant normalizedUpdatedAt = BiRepositoryArguments.requireInstant(updatedAt, "updatedAt");
        long normalizedVersion = BiRepositoryArguments.requireVersion(expectedVersionNo);
        if (isDefault) {
            transactionGuard.requireActive();
            List<BiDashboardEntity> locked = BiLiveMapper.list(dashboardMapper,
                    new QueryWrapper<BiDashboardEntity>()
                            .eq("app_id", normalizedAppId)
                            .and(query -> query.eq("id", normalizedDashboardId)
                                    .or().eq("is_default", true))
                            .orderByAsc("id")
                            .last("for update"));
            BiDashboardEntity target = locked.stream()
                    .filter(entity -> normalizedDashboardId.equals(entity.getId()))
                    .findFirst().orElse(null);
            if (target == null
                    || target.getUpdatedAt().isAfter(normalizedUpdatedAt)
                    || target.getVersionNo() != normalizedVersion) {
                return false;
            }
            if (locked.stream()
                    .filter(BiDashboardEntity::isDefault)
                    .filter(entity -> !normalizedDashboardId.equals(entity.getId()))
                    .anyMatch(entity -> entity.getUpdatedAt().isAfter(normalizedUpdatedAt))) {
                return false;
            }
            dashboardMapper.update(null, new UpdateWrapper<BiDashboardEntity>()
                    .set("is_default", false)
                    .set("updated_by", normalizedActorId)
                    .set("updated_at", normalizedUpdatedAt)
                    .setSql("version_no = version_no + 1")
                    .eq("app_id", normalizedAppId)
                    .eq("is_default", true)
                    .ne("id", normalizedDashboardId));
            return dashboardMapper.update(null, new UpdateWrapper<BiDashboardEntity>()
                    .set("is_default", true).set("display_order", displayOrder)
                    .set("updated_by", normalizedActorId).set("updated_at", normalizedUpdatedAt)
                    .setSql("version_no = version_no + 1")
                    .eq("app_id", normalizedAppId)
                    .eq("id", normalizedDashboardId)
                    .eq("version_no", normalizedVersion)) == 1;
        }
        return dashboardMapper.update(null, new UpdateWrapper<BiDashboardEntity>()
                .set("is_default", isDefault).set("display_order", displayOrder)
                .set("updated_by", normalizedActorId).set("updated_at", normalizedUpdatedAt)
                .setSql("version_no = version_no + 1").eq("app_id", normalizedAppId)
                .eq("id", normalizedDashboardId).le("updated_at", normalizedUpdatedAt)
                .eq("version_no", normalizedVersion)) == 1;
    }

    private QueryWrapper<BiDashboardEntity> pageQuery(
            Long appId, String keyword, Boolean enabled, BiVersionStatus versionStatus
    ) {
        QueryWrapper<BiDashboardEntity> query = new QueryWrapper<BiDashboardEntity>()
                .eq("app_id", appId(appId));
        String normalized = BiRepositoryArguments.keyword(keyword);
        if (normalized != null) {
            query.and(part -> part.apply("lower(dashboard_code) like {0}", "%" + normalized + "%")
                    .or().apply("lower(dashboard_name) like {0}", "%" + normalized + "%"));
        }
        if (enabled != null) {
            query.eq("enabled", enabled);
        }
        if (versionStatus != null) {
            query.exists("select 1 from bi_dashboard_version v where "
                    + "v.app_id = bi_dashboard.app_id and v.dashboard_id = bi_dashboard.id "
                    + "and v.status = {0}", versionStatus.name());
        }
        return query;
    }

    private QueryWrapper<BiDashboardEntity> visibleQuery(Long appId) {
        return new QueryWrapper<BiDashboardEntity>().eq("app_id", appId(appId))
                .eq("enabled", true).isNotNull("current_published_version_id")
                .exists("select 1 from bi_dashboard_version v where "
                        + "v.app_id = bi_dashboard.app_id and v.dashboard_id = bi_dashboard.id "
                        + "and v.id = bi_dashboard.current_published_version_id "
                        + "and v.status = 'PUBLISHED'");
    }

    private Optional<BiDashboardVersion> load(Long appId, Long versionId, BiVersionStatus status, boolean lock) {
        if (contentCache == null || lock) return loadDirect(appId, versionId, status, lock);
        var row = contentCache.read(BiNativeMetadataDefinitions.BI_DASHBOARD, CacheDataScope.app(appId(appId)),
                () -> loadBodyDirect(appId, versionId, status),
                () -> versionMapper.selectDescriptor(appId(appId), id(versionId, "versionId"), status == null ? null : status.name()),
                this::exactBodies);
        return Optional.ofNullable(row).map(converter::toCachedDomain);
    }

    private BiDashboardVersionEntity loadBodyDirect(Long appId, Long versionId, BiVersionStatus status) {
        var domain = loadDirect(appId, versionId, status, false).orElse(null);
        if (domain == null) return null;
        var row = converter.toEntity(domain);
        row.setChildrenPayload(converter.childrenPayload(domain));
        return row;
    }

    private List<BiDashboardVersionEntity> directRows(Long appId, List<Long> ids) {
        return composeBodies(BiLiveMapper.list(versionMapper, new QueryWrapper<BiDashboardVersionEntity>().eq("app_id", appId).in("id", ids)), null);
    }

    private List<BiDashboardVersionEntity> exactBodies(List<io.saasforge.metadatachange.core.MetadataContentReference> references) {
        return composeBodies(versionMapper.selectExactBodies(references), references);
    }

    private List<BiDashboardVersionEntity> composeBodies(List<BiDashboardVersionEntity> parents,
            List<io.saasforge.metadatachange.core.MetadataContentReference> references) {
        if (parents.isEmpty()) return List.of();
        Long app = parents.getFirst().getAppId();
        var ids = parents.stream().map(BiDashboardVersionEntity::getId).toList();
        var widgets = BiLiveMapper.list(widgetMapper, new QueryWrapper<BiDashboardWidgetEntity>().eq("app_id", app).in("dashboard_version_id", ids));
        var filters = BiLiveMapper.list(filterMapper, new QueryWrapper<BiDashboardFilterEntity>().eq("app_id", app).in("dashboard_version_id", ids));
        var bindings = BiLiveMapper.list(bindingMapper, new QueryWrapper<BiDashboardFilterBindingEntity>().eq("app_id", app).in("dashboard_version_id", ids));
        // Re-read authoritative revision after all child queries: a concurrent replacement cannot fill an old key.
        var confirmed = (references == null ? parents : versionMapper.selectExactDescriptors(references)).stream().collect(java.util.stream.Collectors.toMap(BiDashboardVersionEntity::getId, row -> row));
        var result = new java.util.ArrayList<BiDashboardVersionEntity>();
        for (var parent : parents) {
            var verified = confirmed.get(parent.getId());
            if (verified == null || verified.getVersionNo() != parent.getVersionNo()
                    || !Objects.equals(verified.getContentDigest(), parent.getContentDigest())) continue;
            var domain = converter.toDomain(parent, widgets.stream().filter(child -> child.getDashboardVersionId().equals(parent.getId())).toList(), filters.stream().filter(child -> child.getDashboardVersionId().equals(parent.getId())).toList(), bindings.stream().filter(child -> child.getDashboardVersionId().equals(parent.getId())).toList());
            parent.setChildrenPayload(converter.childrenPayload(domain));
            result.add(parent);
        }
        return List.copyOf(result);
    }

    private Optional<BiDashboardVersion> loadDirect(
            Long appId, Long versionId, BiVersionStatus status, boolean lock
    ) {
        QueryWrapper<BiDashboardVersionEntity> query = new QueryWrapper<BiDashboardVersionEntity>()
                .eq("app_id", appId(appId)).eq("id", id(versionId, "versionId"));
        if (status != null) {
            query.eq("status", status.name());
        }
        if (lock) {
            query.last("for update");
        }
        BiDashboardVersionEntity parent = BiLiveMapper.one(versionMapper, query);
        if (parent == null) {
            return Optional.empty();
        }
        List<BiDashboardWidgetEntity> widgets = BiLiveMapper.list(widgetMapper,
                new QueryWrapper<BiDashboardWidgetEntity>().eq("app_id", appId(appId))
                        .eq("dashboard_version_id", versionId).orderByAsc("order_no", "id"));
        List<BiDashboardFilterEntity> filters = BiLiveMapper.list(filterMapper,
                new QueryWrapper<BiDashboardFilterEntity>().eq("app_id", appId(appId))
                        .eq("dashboard_version_id", versionId).orderByAsc("order_no", "id"));
        List<BiDashboardFilterBindingEntity> bindings = BiLiveMapper.list(bindingMapper,
                new QueryWrapper<BiDashboardFilterBindingEntity>().eq("app_id", appId(appId))
                        .eq("dashboard_version_id", versionId).orderByAsc("id"));
        return Optional.of(converter.toDomain(parent, widgets, filters, bindings));
    }

    private void insertChildren(BiDashboardVersion version) {
        List<BiDashboardWidgetEntity> widgets = converter.toWidgetEntities(version);
        List<BiDashboardFilterEntity> filters = converter.toFilterEntities(version);
        Map<Long, Long> chartDatasets = resolveChartDatasets(version);
        widgets.forEach(widgetMapper::insert);
        filters.forEach(filterMapper::insert);
        converter.toBindingEntities(version, widgets, filters, chartDatasets::get)
                .forEach(bindingMapper::insert);
    }

    private Map<Long, Long> resolveChartDatasets(BiDashboardVersion version) {
        Set<Long> chartIds = version.filterBindings().stream()
                .map(binding -> binding.chartVersionId()).collect(Collectors.toSet());
        if (chartIds.isEmpty()) {
            return Map.of();
        }
        List<BiChartVersionEntity> rows = BiLiveMapper.list(chartVersionMapper,
                new QueryWrapper<BiChartVersionEntity>().select("id", "dataset_version_id")
                        .eq("app_id", appId(version.appId())).in("id", chartIds));
        Map<Long, Long> result = new HashMap<>();
        rows.forEach(row -> result.put(row.getId(), row.getDatasetVersionId()));
        if (result.size() != chartIds.size()) {
            throw new IllegalArgumentException("Dashboard binding references unknown App Chart version");
        }
        return Map.copyOf(result);
    }

    private void deleteChildren(Long appId, Long versionId) {
        bindingMapper.delete(new QueryWrapper<BiDashboardFilterBindingEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_version_id", id(versionId, "versionId")));
        filterMapper.delete(new QueryWrapper<BiDashboardFilterEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_version_id", id(versionId, "versionId")));
        widgetMapper.delete(new QueryWrapper<BiDashboardWidgetEntity>()
                .eq("app_id", appId(appId)).eq("dashboard_version_id", id(versionId, "versionId")));
    }

    private static void requireDraft(BiDashboardVersion draft) {
        Objects.requireNonNull(draft, "draft");
        if (draft.status() != BiVersionStatus.DRAFT) {
            throw new IllegalArgumentException("draft status is required");
        }
    }

    private static void requirePublished(
            BiDashboardVersion published, Long appId, Long dashboardId
    ) {
        Objects.requireNonNull(published, "published");
        if (published.status() != BiVersionStatus.PUBLISHED
                || !published.appId().equals(appId(appId))
                || !published.dashboardId().equals(id(dashboardId, "dashboardId"))) {
            throw new IllegalArgumentException("published Dashboard identity/status mismatch");
        }
    }

    private static Long appId(Long value) {
        return BiRepositoryArguments.requireId(value, "appId");
    }

    private static Long id(Long value, String field) {
        return BiRepositoryArguments.requireId(value, field);
    }
}
