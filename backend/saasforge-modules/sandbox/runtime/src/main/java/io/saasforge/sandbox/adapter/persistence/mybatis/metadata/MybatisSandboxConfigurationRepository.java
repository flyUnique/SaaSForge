package io.saasforge.sandbox.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationConflictException;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.PrincipalType;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisSandboxConfigurationRepository implements SandboxConfigurationRepository {
    @Override public List<SandboxProviderRouteRow> pageProviderRouteHistory(MetadataScope scope, Long appId, String code, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return providerRouteMapper.selectList(providerRouteHistoryQuery(scope, appId, code).orderByDesc("route_version", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(MybatisSandboxConfigurationRepository::providerRouteRow).toList();
    }
    @Override public long countProviderRouteHistory(MetadataScope scope, Long appId, String code) {
        return providerRouteMapper.selectCount(providerRouteHistoryQuery(scope, appId, code));
    }
    @Override public Optional<SandboxProviderRouteRow> findProviderRouteHistory(MetadataScope scope, Long appId, String code, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("Invalid revision id");
        return Optional.ofNullable(providerRouteMapper.selectOne(providerRouteHistoryQuery(scope, appId, code).eq("id", id)))
                .map(MybatisSandboxConfigurationRepository::providerRouteRow);
    }
    @Override public Optional<SandboxProviderRouteRow> latestProviderRouteHistory(MetadataScope scope, Long appId, String code) {
        return pageProviderRouteHistory(scope, appId, code, 0, 1).stream().findFirst();
    }
    private static QueryWrapper<SandboxProviderRouteEntity> providerRouteHistoryQuery(MetadataScope scope, Long appId, String code) {
        if (scope == null || code == null || code.isBlank()
                || (scope == MetadataScope.GLOBAL ? appId != null : appId == null || appId <= 0)) {
            throw new IllegalArgumentException("Exact sandbox owner and code required");
        }
        return scoped(new QueryWrapper<SandboxProviderRouteEntity>().eq("metadata_scope", scope.name()).eq("code", code), scope, appId);
    }

    @Override public List<SandboxProfileRow> pageProfileHistory(MetadataScope scope, Long appId, String code, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return profileMapper.selectList(profileHistoryQuery(scope, appId, code).orderByDesc("profile_version", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(MybatisSandboxConfigurationRepository::profileRow).toList();
    }
    @Override public long countProfileHistory(MetadataScope scope, Long appId, String code) {
        return profileMapper.selectCount(profileHistoryQuery(scope, appId, code));
    }
    @Override public Optional<SandboxProfileRow> findProfileHistory(MetadataScope scope, Long appId, String code, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("Invalid revision id");
        return Optional.ofNullable(profileMapper.selectOne(profileHistoryQuery(scope, appId, code).eq("id", id)))
                .map(MybatisSandboxConfigurationRepository::profileRow);
    }
    @Override public Optional<SandboxProfileRow> latestProfileHistory(MetadataScope scope, Long appId, String code) {
        return pageProfileHistory(scope, appId, code, 0, 1).stream().findFirst();
    }
    private static QueryWrapper<SandboxProfileEntity> profileHistoryQuery(MetadataScope scope, Long appId, String code) {
        if (scope == null || code == null || code.isBlank()
                || (scope == MetadataScope.GLOBAL ? appId != null : appId == null || appId <= 0)) {
            throw new IllegalArgumentException("Exact sandbox owner and code required");
        }
        return scoped(new QueryWrapper<SandboxProfileEntity>().eq("metadata_scope", scope.name()).eq("code", code), scope, appId);
    }

    @Override public List<SandboxTemplateRow> pageTemplateHistory(MetadataScope scope, Long appId, String code, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history page");
        return templateMapper.selectList(templateHistoryQuery(scope, appId, code).orderByDesc("template_version", "id")
                .last("limit " + limit + " offset " + offset)).stream().map(MybatisSandboxConfigurationRepository::templateRow).toList();
    }
    @Override public long countTemplateHistory(MetadataScope scope, Long appId, String code) {
        return templateMapper.selectCount(templateHistoryQuery(scope, appId, code));
    }
    @Override public Optional<SandboxTemplateRow> findTemplateHistory(MetadataScope scope, Long appId, String code, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("Invalid revision id");
        return Optional.ofNullable(templateMapper.selectOne(templateHistoryQuery(scope, appId, code).eq("id", id)))
                .map(MybatisSandboxConfigurationRepository::templateRow);
    }
    @Override public Optional<SandboxTemplateRow> latestTemplateHistory(MetadataScope scope, Long appId, String code) {
        return pageTemplateHistory(scope, appId, code, 0, 1).stream().findFirst();
    }
    private static QueryWrapper<SandboxTemplateEntity> templateHistoryQuery(MetadataScope scope, Long appId, String code) {
        if (scope == null || code == null || code.isBlank()
                || (scope == MetadataScope.GLOBAL ? appId != null : appId == null || appId <= 0)) {
            throw new IllegalArgumentException("Exact sandbox owner and code required");
        }
        return scoped(new QueryWrapper<SandboxTemplateEntity>().eq("metadata_scope", scope.name()).eq("code", code), scope, appId);
    }


    private final SandboxTemplateMapper templateMapper;
    private final SandboxProfileMapper profileMapper;
    private final SandboxProviderRouteMapper providerRouteMapper;

    public MybatisSandboxConfigurationRepository(
            SandboxTemplateMapper templateMapper,
            SandboxProfileMapper profileMapper,
            SandboxProviderRouteMapper providerRouteMapper
    ) {
        this.templateMapper = Objects.requireNonNull(templateMapper, "templateMapper must not be null");
        this.profileMapper = Objects.requireNonNull(profileMapper, "profileMapper must not be null");
        this.providerRouteMapper = Objects.requireNonNull(
                providerRouteMapper,
                "providerRouteMapper must not be null"
        );
    }

    @Override
    public List<SandboxTemplateRow> listTemplates(long appId) {
        return templateMapper.selectList(templateListQuery(appId)).stream()
                .map(MybatisSandboxConfigurationRepository::templateRow)
                .toList();
    }

    @Override
    public List<SandboxProfileRow> listProfiles(long appId) {
        return profileMapper.selectList(profileListQuery(appId)).stream()
                .map(MybatisSandboxConfigurationRepository::profileRow)
                .toList();
    }

    @Override
    public List<SandboxProviderRouteRow> listProviderRoutes(long appId) {
        return providerRouteMapper.selectList(providerRouteListQuery(appId)).stream()
                .map(MybatisSandboxConfigurationRepository::providerRouteRow)
                .toList();
    }

    @Override
    public Optional<SandboxTemplateRow> findTemplate(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        return Optional.ofNullable(templateMapper.selectOne(templateIdentityQuery(scope, appId, code, version)))
                .map(MybatisSandboxConfigurationRepository::templateRow);
    }

    @Override
    public Optional<SandboxProfileRow> findProfile(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        return Optional.ofNullable(profileMapper.selectOne(profileIdentityQuery(scope, appId, code, version)))
                .map(MybatisSandboxConfigurationRepository::profileRow);
    }

    @Override
    public Optional<SandboxProviderRouteRow> findProviderRoute(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        return Optional.ofNullable(providerRouteMapper.selectOne(providerRouteIdentityQuery(scope, appId, code, version)))
                .map(MybatisSandboxConfigurationRepository::providerRouteRow);
    }

    @Override
    public SandboxTemplateRow upsertTemplate(SandboxTemplateDraft draft, Long expectedVersionNo) {
        SandboxTemplateEntity current = templateMapper.selectOne(templateIdentityQuery(
                draft.scope(),
                draft.appId(),
                draft.code(),
                draft.version()
        ));
        if (current == null) {
            requireExpectedCreate(expectedVersionNo, "template", draft.code(), draft.version());
            SandboxTemplateEntity created = new SandboxTemplateEntity();
            created.setId(draft.id());
            created.setMetadataScope(draft.scope().name());
            created.setAppId(draft.appId());
            created.setCode(draft.code());
            created.setTemplateVersion(draft.version());
            created.setDigest(draft.digest());
            created.setTemplateSnapshot(draft.templateSnapshot());
            created.setEnabled(draft.enabled());
            created.setPublishedAt(draft.now());
            created.setCreatedAt(draft.now());
            created.setUpdatedAt(draft.now());
            created.setVersionNo(0L);
            setCreatedActor(created, draft.actorType(), draft.actorId());
            setUpdatedActor(created, draft.actorType(), draft.actorId());
            templateMapper.insert(created);
            return templateRow(created);
        }
        if (expectedVersionNo == null || !Objects.equals(current.getVersionNo(), expectedVersionNo)) {
            throw new SandboxConfigurationConflictException("template", draft.code(), draft.version());
        }
        SandboxTemplateEntity updated = new SandboxTemplateEntity();
        updated.setDigest(draft.digest());
        updated.setTemplateSnapshot(draft.templateSnapshot());
        updated.setEnabled(draft.enabled());
        updated.setUpdatedAt(draft.now());
        updated.setVersionNo(expectedVersionNo + 1);
        setUpdatedActor(updated, draft.actorType(), draft.actorId());
        if (templateMapper.update(updated, versionedUpdate(current)) != 1) {
            throw new SandboxConfigurationConflictException("template", draft.code(), draft.version());
        }
        return templateRow(templateMapper.selectById(current.getId()));
    }

    @Override
    public SandboxProfileRow upsertProfile(SandboxProfileDraft draft, Long expectedVersionNo) {
        SandboxProfileEntity current = profileMapper.selectOne(profileIdentityQuery(
                draft.scope(),
                draft.appId(),
                draft.code(),
                draft.version()
        ));
        if (current == null) {
            requireExpectedCreate(expectedVersionNo, "profile", draft.code(), draft.version());
            SandboxProfileEntity created = new SandboxProfileEntity();
            created.setId(draft.id());
            created.setMetadataScope(draft.scope().name());
            created.setAppId(draft.appId());
            created.setCode(draft.code());
            created.setProfileVersion(draft.version());
            created.setDigest(draft.digest());
            created.setTtlSeconds(draft.ttlSeconds());
            created.setNetworkAllowed(draft.networkAllowed());
            created.setBackgroundProcessAllowed(draft.backgroundProcessAllowed());
            created.setEnabled(draft.enabled());
            created.setPublishedAt(draft.now());
            created.setCreatedAt(draft.now());
            created.setUpdatedAt(draft.now());
            created.setVersionNo(0L);
            setCreatedActor(created, draft.actorType(), draft.actorId());
            setUpdatedActor(created, draft.actorType(), draft.actorId());
            profileMapper.insert(created);
            return profileRow(created);
        }
        if (expectedVersionNo == null || !Objects.equals(current.getVersionNo(), expectedVersionNo)) {
            throw new SandboxConfigurationConflictException("profile", draft.code(), draft.version());
        }
        SandboxProfileEntity updated = new SandboxProfileEntity();
        updated.setDigest(draft.digest());
        updated.setTtlSeconds(draft.ttlSeconds());
        updated.setNetworkAllowed(draft.networkAllowed());
        updated.setBackgroundProcessAllowed(draft.backgroundProcessAllowed());
        updated.setEnabled(draft.enabled());
        updated.setUpdatedAt(draft.now());
        updated.setVersionNo(expectedVersionNo + 1);
        setUpdatedActor(updated, draft.actorType(), draft.actorId());
        if (profileMapper.update(updated, versionedProfileUpdate(current)) != 1) {
            throw new SandboxConfigurationConflictException("profile", draft.code(), draft.version());
        }
        return profileRow(profileMapper.selectById(current.getId()));
    }

    @Override
    public SandboxProviderRouteRow upsertProviderRoute(SandboxProviderRouteDraft draft, Long expectedVersionNo) {
        SandboxProviderRouteEntity current = providerRouteMapper.selectOne(providerRouteIdentityQuery(
                draft.scope(),
                draft.appId(),
                draft.code(),
                draft.version()
        ));
        if (current == null) {
            requireExpectedCreate(expectedVersionNo, "provider route", draft.code(), draft.version());
            SandboxProviderRouteEntity created = new SandboxProviderRouteEntity();
            created.setId(draft.id());
            created.setMetadataScope(draft.scope().name());
            created.setAppId(draft.appId());
            created.setCode(draft.code());
            created.setRouteVersion(draft.version());
            created.setTemplateScope(draft.templateScope().name());
            created.setTemplateAppId(draft.templateAppId());
            created.setTemplateCode(draft.templateCode());
            created.setTemplateVersion(draft.templateVersion());
            created.setTemplateDigest(draft.templateDigest());
            created.setProviderCode(draft.providerCode());
            created.setProtocolVersion(draft.protocolVersion());
            created.setRouteDigest(draft.routeDigest());
            created.setRouteSnapshot(draft.routeSnapshot());
            created.setEnabled(draft.enabled());
            created.setPublishedAt(draft.now());
            created.setCreatedAt(draft.now());
            created.setUpdatedAt(draft.now());
            created.setVersionNo(0L);
            setCreatedActor(created, draft.actorType(), draft.actorId());
            setUpdatedActor(created, draft.actorType(), draft.actorId());
            providerRouteMapper.insert(created);
            return providerRouteRow(created);
        }
        if (expectedVersionNo == null || !Objects.equals(current.getVersionNo(), expectedVersionNo)) {
            throw new SandboxConfigurationConflictException("provider route", draft.code(), draft.version());
        }
        SandboxProviderRouteEntity updated = new SandboxProviderRouteEntity();
        updated.setTemplateScope(draft.templateScope().name());
        updated.setTemplateAppId(draft.templateAppId());
        updated.setTemplateCode(draft.templateCode());
        updated.setTemplateVersion(draft.templateVersion());
        updated.setTemplateDigest(draft.templateDigest());
        updated.setProviderCode(draft.providerCode());
        updated.setProtocolVersion(draft.protocolVersion());
        updated.setRouteDigest(draft.routeDigest());
        updated.setRouteSnapshot(draft.routeSnapshot());
        updated.setEnabled(draft.enabled());
        updated.setUpdatedAt(draft.now());
        updated.setVersionNo(expectedVersionNo + 1);
        setUpdatedActor(updated, draft.actorType(), draft.actorId());
        if (providerRouteMapper.update(updated, versionedProviderRouteUpdate(current)) != 1) {
            throw new SandboxConfigurationConflictException("provider route", draft.code(), draft.version());
        }
        return providerRouteRow(providerRouteMapper.selectById(current.getId()));
    }

    @Override
    public Optional<SandboxTemplateRow> lockTemplate(MetadataScope scope, Long appId, String code, int version) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                || org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("SANDBOX_CONFIGURATION_TRANSACTION_REQUIRED");
        }
        return Optional.ofNullable(templateMapper.selectOne(templateIdentityQuery(scope, appId, code, version).last("for share")))
                .map(MybatisSandboxConfigurationRepository::templateRow);
    }

    private static void requireExpectedCreate(Long expectedVersionNo, String resourceType, String code, int version) {
        if (expectedVersionNo != null && expectedVersionNo != 0L) {
            throw new SandboxConfigurationConflictException(resourceType, code, version);
        }
    }

    private static QueryWrapper<SandboxTemplateEntity> templateListQuery(long appId) {
        return Wrappers.query(new SandboxTemplateEntity())
                .and(wrapper -> wrapper
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .or()
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", appId))
                .orderByAsc("code", "template_version", "metadata_scope");
    }

    private static QueryWrapper<SandboxProfileEntity> profileListQuery(long appId) {
        return Wrappers.query(new SandboxProfileEntity())
                .and(wrapper -> wrapper
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .or()
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", appId))
                .orderByAsc("code", "profile_version", "metadata_scope");
    }

    private static QueryWrapper<SandboxProviderRouteEntity> providerRouteListQuery(long appId) {
        return Wrappers.query(new SandboxProviderRouteEntity())
                .and(wrapper -> wrapper
                        .eq("metadata_scope", MetadataScope.GLOBAL.name())
                        .isNull("app_id")
                        .or()
                        .eq("metadata_scope", MetadataScope.APP.name())
                        .eq("app_id", appId))
                .orderByAsc("code", "route_version", "metadata_scope");
    }

    private static QueryWrapper<SandboxTemplateEntity> templateIdentityQuery(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        QueryWrapper<SandboxTemplateEntity> query = Wrappers.query(new SandboxTemplateEntity())
                .eq("metadata_scope", scope.name())
                .eq("code", code)
                .eq("template_version", version);
        return scoped(query, scope, appId);
    }

    private static QueryWrapper<SandboxProfileEntity> profileIdentityQuery(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        QueryWrapper<SandboxProfileEntity> query = Wrappers.query(new SandboxProfileEntity())
                .eq("metadata_scope", scope.name())
                .eq("code", code)
                .eq("profile_version", version);
        return scoped(query, scope, appId);
    }

    private static QueryWrapper<SandboxProviderRouteEntity> providerRouteIdentityQuery(
            MetadataScope scope,
            Long appId,
            String code,
            int version
    ) {
        QueryWrapper<SandboxProviderRouteEntity> query = Wrappers.query(new SandboxProviderRouteEntity())
                .eq("metadata_scope", scope.name())
                .eq("code", code)
                .eq("route_version", version);
        return scoped(query, scope, appId);
    }

    private static <T> QueryWrapper<T> scoped(QueryWrapper<T> query, MetadataScope scope, Long appId) {
        new io.saasforge.metadata.MetadataOwner(scope, appId, null)
                .requireSupported(java.util.Set.of(MetadataScope.GLOBAL, MetadataScope.APP));
        if (scope == MetadataScope.GLOBAL) {
            return query.isNull("app_id");
        }
        return query.eq("app_id", appId);
    }

    private static UpdateWrapper<SandboxTemplateEntity> versionedUpdate(SandboxTemplateEntity current) {
        return Wrappers.update(new SandboxTemplateEntity())
                .eq("id", current.getId())
                .eq("version_no", current.getVersionNo());
    }

    private static UpdateWrapper<SandboxProfileEntity> versionedProfileUpdate(SandboxProfileEntity current) {
        return Wrappers.update(new SandboxProfileEntity())
                .eq("id", current.getId())
                .eq("version_no", current.getVersionNo());
    }

    private static UpdateWrapper<SandboxProviderRouteEntity> versionedProviderRouteUpdate(
            SandboxProviderRouteEntity current
    ) {
        return Wrappers.update(new SandboxProviderRouteEntity())
                .eq("id", current.getId())
                .eq("version_no", current.getVersionNo());
    }

    private static SandboxTemplateRow templateRow(SandboxTemplateEntity entity) {
        return new SandboxTemplateRow(
                entity.getId(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getAppId(),
                entity.getCode(),
                entity.getTemplateVersion(),
                entity.getDigest(),
                io.saasforge.sandbox.core.metadata.SandboxConfigurationJson.canonicalize(entity.getTemplateSnapshot()),
                Boolean.TRUE.equals(entity.getEnabled()),
                entity.getPublishedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                principalType(entity.getCreatedByType()),
                entity.getCreatedById(),
                principalType(entity.getUpdatedByType()),
                entity.getUpdatedById()
        );
    }

    private static SandboxProfileRow profileRow(SandboxProfileEntity entity) {
        return new SandboxProfileRow(
                entity.getId(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getAppId(),
                entity.getCode(),
                entity.getProfileVersion(),
                entity.getDigest(),
                entity.getTtlSeconds(),
                Boolean.TRUE.equals(entity.getNetworkAllowed()),
                Boolean.TRUE.equals(entity.getBackgroundProcessAllowed()),
                Boolean.TRUE.equals(entity.getEnabled()),
                entity.getPublishedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                principalType(entity.getCreatedByType()),
                entity.getCreatedById(),
                principalType(entity.getUpdatedByType()),
                entity.getUpdatedById()
        );
    }

    private static SandboxProviderRouteRow providerRouteRow(SandboxProviderRouteEntity entity) {
        return new SandboxProviderRouteRow(
                entity.getId(),
                MetadataScope.valueOf(entity.getMetadataScope()),
                entity.getAppId(),
                entity.getCode(),
                entity.getRouteVersion(),
                MetadataScope.valueOf(entity.getTemplateScope()),
                entity.getTemplateAppId(),
                entity.getTemplateCode(),
                entity.getTemplateVersion(),
                entity.getTemplateDigest(),
                entity.getProviderCode(),
                entity.getProtocolVersion(),
                entity.getRouteDigest(),
                io.saasforge.sandbox.core.metadata.SandboxConfigurationJson.canonicalize(entity.getRouteSnapshot()),
                Boolean.TRUE.equals(entity.getEnabled()),
                entity.getPublishedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                principalType(entity.getCreatedByType()),
                entity.getCreatedById(),
                principalType(entity.getUpdatedByType()),
                entity.getUpdatedById()
        );
    }

    private static PrincipalType principalType(String value) {
        return value == null ? PrincipalType.SYSTEM : PrincipalType.valueOf(value);
    }

    private static void setCreatedActor(SandboxTemplateEntity entity, PrincipalType actorType, Long actorId) {
        entity.setCreatedByType(actorType.name());
        entity.setCreatedById(actorId);
    }

    private static void setCreatedActor(SandboxProfileEntity entity, PrincipalType actorType, Long actorId) {
        entity.setCreatedByType(actorType.name());
        entity.setCreatedById(actorId);
    }

    private static void setCreatedActor(SandboxProviderRouteEntity entity, PrincipalType actorType, Long actorId) {
        entity.setCreatedByType(actorType.name());
        entity.setCreatedById(actorId);
    }

    private static void setUpdatedActor(SandboxTemplateEntity entity, PrincipalType actorType, Long actorId) {
        entity.setUpdatedByType(actorType.name());
        entity.setUpdatedById(actorId);
    }

    private static void setUpdatedActor(SandboxProfileEntity entity, PrincipalType actorType, Long actorId) {
        entity.setUpdatedByType(actorType.name());
        entity.setUpdatedById(actorId);
    }

    private static void setUpdatedActor(SandboxProviderRouteEntity entity, PrincipalType actorType, Long actorId) {
        entity.setUpdatedByType(actorType.name());
        entity.setUpdatedById(actorId);
    }
}
