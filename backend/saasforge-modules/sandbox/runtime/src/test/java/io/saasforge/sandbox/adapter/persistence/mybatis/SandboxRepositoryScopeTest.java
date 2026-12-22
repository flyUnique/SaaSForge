package io.saasforge.sandbox.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxTemplateRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProfileRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProviderRouteRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxConfigurationRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxInstanceRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.MybatisSandboxOperationRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxInstanceMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationEntity;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.runtime.SandboxOperationMapper;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SandboxRepositoryScopeTest {

    @Test
    void metadataRepositoryKeepsGlobalAndAppLookupPathsSeparate() {
        SandboxTemplateMapper mapper = mock(SandboxTemplateMapper.class);
        MybatisSandboxTemplateRepository repository = new MybatisSandboxTemplateRepository(
                mapper,
                new SandboxTemplateEntityConverter()
        );

        repository.findGlobalTemplateByCodeVersion("python", 1);
        Wrapper<SandboxTemplateEntity> global = capturedSelectOne(mapper);
        assertThat(global.getSqlSegment())
                .contains("scope", "app_id IS NULL", "code", "template_version");

        clearInvocations(mapper);
        repository.findAppTemplateByCodeVersion(new SandboxAppMetadataScope(2L), "python", 1);
        Wrapper<SandboxTemplateEntity> app = capturedSelectOne(mapper);
        assertThat(app.getSqlSegment())
                .contains("scope", "app_id", "code", "template_version")
                .doesNotContain("app_id IS NULL");
    }

    @Test
    void designerCatalogListsOnlyEnabledMetadataFromExplicitGlobalOrAppScope() {
        SandboxTemplateMapper templateMapper = mock(SandboxTemplateMapper.class);
        SandboxProfileMapper profileMapper = mock(SandboxProfileMapper.class);
        SandboxProviderRouteMapper routeMapper = mock(SandboxProviderRouteMapper.class);
        MybatisSandboxTemplateRepository templates = new MybatisSandboxTemplateRepository(
                templateMapper,
                new SandboxTemplateEntityConverter()
        );
        MybatisSandboxProfileRepository profiles = new MybatisSandboxProfileRepository(
                profileMapper,
                new SandboxProfileEntityConverter()
        );
        MybatisSandboxProviderRouteRepository routes = new MybatisSandboxProviderRouteRepository(
                routeMapper,
                new SandboxProviderRouteEntityConverter()
        );

        templates.listEnabledGlobalTemplates();
        assertThat(capturedTemplateSelectList(templateMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL", "enabled");
        clearInvocations(templateMapper);
        templates.listEnabledAppTemplates(new SandboxAppMetadataScope(201L));
        assertThat(capturedTemplateSelectList(templateMapper).getSqlSegment())
                .contains("scope", "app_id", "enabled")
                .doesNotContain("app_id IS NULL");

        profiles.listGlobalProfiles();
        assertThat(capturedProfileSelectList(profileMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL");
        clearInvocations(profileMapper);
        profiles.listAppProfiles(new SandboxAppMetadataScope(202L));
        assertThat(capturedProfileSelectList(profileMapper).getSqlSegment())
                .contains("scope", "app_id")
                .doesNotContain("app_id IS NULL");

        routes.listEnabledGlobalRoutes();
        assertThat(capturedRouteSelectList(routeMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL", "enabled");
        clearInvocations(routeMapper);
        routes.listEnabledAppRoutes(new SandboxAppMetadataScope(203L));
        assertThat(capturedRouteSelectList(routeMapper).getSqlSegment())
                .contains("scope", "app_id", "enabled")
                .doesNotContain("app_id IS NULL");
    }

    @Test
    void runtimeInstanceRepositoryAlwaysFiltersTenantAndSourceApp() {
        SandboxInstanceMapper mapper = mock(SandboxInstanceMapper.class);
        MybatisSandboxInstanceRepository repository = new MybatisSandboxInstanceRepository(
                mapper,
                new SandboxInstanceEntityConverter()
        );
        SandboxRuntimeScope scope = new SandboxRuntimeScope(101L, 202L);

        repository.findById(scope, 7001L);

        Wrapper<SandboxInstanceEntity> query = capturedSelectOne(mapper);
        assertThat(query.getSqlSegment()).contains("tenant_id", "source_app_id", "id");
    }

    @Test
    void logicalExpiryScanIncludesRotationsThatMayHaveStalled() {
        SandboxInstanceMapper mapper = mock(SandboxInstanceMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of());
        MybatisSandboxInstanceRepository repository = new MybatisSandboxInstanceRepository(
                mapper,
                new SandboxInstanceEntityConverter());

        repository.findExpiredLive(Instant.parse("2026-09-11T00:00:00Z"), 50);

        QueryWrapper<SandboxInstanceEntity> query = (QueryWrapper<SandboxInstanceEntity>)
                capturedInstanceSelectList(mapper);
        assertThat(query.getSqlSegment()).contains("status", "expires_at", "limit 50");
        assertThat(query.getParamNameValuePairs().values())
                .contains(io.saasforge.sandbox.core.runtime.SandboxInstanceStatus.ROTATING.name());
    }

    @Test
    void physicalSessionRenewalScanOnlySelectsLiveLogicalSandboxesBeyondTheirPhysicalExpiry() {
        SandboxInstanceMapper mapper = mock(SandboxInstanceMapper.class);
        when(mapper.selectList(any())).thenReturn(List.of());
        MybatisSandboxInstanceRepository repository = new MybatisSandboxInstanceRepository(
                mapper,
                new SandboxInstanceEntityConverter());
        Instant now = Instant.parse("2026-09-11T00:00:00Z");

        repository.findPhysicalSessionsDue(now, now.plusSeconds(3600), 50);

        Wrapper<SandboxInstanceEntity> query = capturedInstanceSelectList(mapper);
        assertThat(query.getSqlSegment()).contains(
                "provider_session_expires_at",
                "expires_at",
                "status",
                "expires_at > provider_session_expires_at",
                "limit 50");
    }

    @Test
    void operationIdempotencyLookupIsScopedByTenantSourceAppAndSandbox() {
        SandboxOperationMapper mapper = mock(SandboxOperationMapper.class);
        MybatisSandboxOperationRepository repository = new MybatisSandboxOperationRepository(
                mapper,
                new SandboxOperationEntityConverter()
        );
        SandboxRuntimeScope scope = new SandboxRuntimeScope(101L, 202L);

        repository.findByIdempotencyKey(scope, 7001L, "idem-1");

        Wrapper<SandboxOperationEntity> query = capturedSelectOne(mapper);
        assertThat(query.getSqlSegment()).contains("tenant_id", "source_app_id", "sandbox_id", "idempotency_key");
    }

    @Test
    void configurationCatalogListsGlobalAndAppRowsWithoutHidingDisabledConfig() {
        SandboxTemplateMapper templateMapper = mock(SandboxTemplateMapper.class);
        SandboxProfileMapper profileMapper = mock(SandboxProfileMapper.class);
        SandboxProviderRouteMapper routeMapper = mock(SandboxProviderRouteMapper.class);
        MybatisSandboxConfigurationRepository repository = new MybatisSandboxConfigurationRepository(
                templateMapper,
                profileMapper,
                routeMapper
        );

        repository.listTemplates(201L);
        assertThat(capturedConfigurationTemplateList(templateMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL", "app_id", "code", "template_version")
                .doesNotContain("enabled");

        repository.listProfiles(202L);
        assertThat(capturedConfigurationProfileList(profileMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL", "app_id", "code", "profile_version")
                .doesNotContain("enabled");

        repository.listProviderRoutes(203L);
        assertThat(capturedConfigurationRouteList(routeMapper).getSqlSegment())
                .contains("scope", "app_id IS NULL", "app_id", "code", "route_version")
                .doesNotContain("enabled");
    }

    @Test
    void configurationRepositoryCreatesGlobalTemplateWithActorAudit() {
        SandboxTemplateMapper templateMapper = mock(SandboxTemplateMapper.class);
        MybatisSandboxConfigurationRepository repository = new MybatisSandboxConfigurationRepository(
                templateMapper,
                mock(SandboxProfileMapper.class),
                mock(SandboxProviderRouteMapper.class)
        );
        Instant now = Instant.parse("2026-09-04T06:30:00Z");

        repository.upsertTemplate(new SandboxConfigurationRepository.SandboxTemplateDraft(
                7001L,
                MetadataScope.GLOBAL,
                null,
                "node20",
                1,
                digest('a'),
                "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"NODE\"}",
                true,
                now,
                PrincipalType.SYS_USER,
                901L
        ), null);

        SandboxTemplateEntity inserted = capturedTemplateInsert(templateMapper);
        assertThat(inserted.getId()).isEqualTo(7001L);
        assertThat(inserted.getMetadataScope()).isEqualTo("GLOBAL");
        assertThat(inserted.getAppId()).isNull();
        assertThat(inserted.getCode()).isEqualTo("node20");
        assertThat(inserted.getTemplateVersion()).isEqualTo(1);
        assertThat(inserted.getTemplateSnapshot()).contains("saasforge-sandbox-runtime-v1");
        assertThat(inserted.getCreatedByType()).isEqualTo("SYS_USER");
        assertThat(inserted.getCreatedById()).isEqualTo(901L);
        assertThat(inserted.getUpdatedByType()).isEqualTo("SYS_USER");
        assertThat(inserted.getUpdatedById()).isEqualTo(901L);
        assertThat(inserted.getVersionNo()).isZero();
    }

    @Test
    void configurationRepositoryUpdatesProfileWithOptimisticVersionAndActorAudit() {
        SandboxProfileMapper profileMapper = mock(SandboxProfileMapper.class);
        MybatisSandboxConfigurationRepository repository = new MybatisSandboxConfigurationRepository(
                mock(SandboxTemplateMapper.class),
                profileMapper,
                mock(SandboxProviderRouteMapper.class)
        );
        SandboxProfileEntity current = new SandboxProfileEntity();
        current.setId(8001L);
        current.setMetadataScope("APP");
        current.setAppId(301L);
        current.setCode("balanced");
        current.setProfileVersion(2);
        current.setPublishedAt(Instant.parse("2026-09-04T06:10:00Z"));
        current.setVersionNo(4L);
        when(profileMapper.selectOne(any())).thenReturn(current);
        when(profileMapper.update(any(), any())).thenReturn(1);
        SandboxProfileEntity saved = new SandboxProfileEntity();
        saved.setId(8001L);
        saved.setMetadataScope("APP");
        saved.setAppId(301L);
        saved.setCode("balanced");
        saved.setProfileVersion(2);
        saved.setDigest(digest('b'));
        saved.setTtlSeconds(600L);
        saved.setNetworkAllowed(false);
        saved.setBackgroundProcessAllowed(true);
        saved.setEnabled(false);
        saved.setPublishedAt(Instant.parse("2026-09-04T06:10:00Z"));
        saved.setCreatedAt(Instant.parse("2026-09-04T06:00:00Z"));
        saved.setUpdatedAt(Instant.parse("2026-09-04T06:40:00Z"));
        saved.setVersionNo(5L);
        saved.setCreatedByType("SYS_USER");
        saved.setCreatedById(11L);
        saved.setUpdatedByType("SYS_USER");
        saved.setUpdatedById(902L);
        when(profileMapper.selectById(8001L)).thenReturn(saved);

        repository.upsertProfile(new SandboxConfigurationRepository.SandboxProfileDraft(
                9001L,
                MetadataScope.APP,
                301L,
                "balanced",
                2,
                digest('b'),
                600L,
                false,
                true,
                false,
                Instant.parse("2026-09-04T06:40:00Z"),
                PrincipalType.SYS_USER,
                902L
        ), 4L);

        SandboxProfileEntity updated = capturedProfileUpdateEntity(profileMapper);
        Wrapper<SandboxProfileEntity> update = capturedProfileUpdateWrapper(profileMapper);
        assertThat(updated.getTtlSeconds()).isEqualTo(600L);
        assertThat(updated.getNetworkAllowed()).isFalse();
        assertThat(updated.getBackgroundProcessAllowed()).isTrue();
        assertThat(updated.getEnabled()).isFalse();
        assertThat(updated.getPublishedAt()).isNull();
        assertThat(updated.getUpdatedByType()).isEqualTo("SYS_USER");
        assertThat(updated.getUpdatedById()).isEqualTo(902L);
        assertThat(updated.getVersionNo()).isEqualTo(5L);
        assertThat(update.getSqlSegment()).contains("id", "version_no");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxTemplateEntity> capturedSelectOne(SandboxTemplateMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectNative(captor.capture(), org.mockito.ArgumentMatchers.eq(true));
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxTemplateEntity> capturedTemplateSelectList(SandboxTemplateMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectNative(captor.capture(), org.mockito.ArgumentMatchers.eq(true));
        return captor.getValue();
    }

    private static SandboxTemplateEntity capturedTemplateInsert(SandboxTemplateMapper mapper) {
        ArgumentCaptor<SandboxTemplateEntity> captor = ArgumentCaptor.forClass(SandboxTemplateEntity.class);
        verify(mapper).insert(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxProfileEntity> capturedProfileSelectList(SandboxProfileMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectNative(captor.capture(), org.mockito.ArgumentMatchers.eq(true));
        return captor.getValue();
    }

    private static SandboxProfileEntity capturedProfileUpdateEntity(SandboxProfileMapper mapper) {
        ArgumentCaptor<SandboxProfileEntity> captor = ArgumentCaptor.forClass(SandboxProfileEntity.class);
        verify(mapper).update(captor.capture(), any());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxProfileEntity> capturedProfileUpdateWrapper(SandboxProfileMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(any(), captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxProviderRouteEntity> capturedRouteSelectList(SandboxProviderRouteMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectNative(captor.capture(), org.mockito.ArgumentMatchers.eq(true));
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxInstanceEntity> capturedSelectOne(SandboxInstanceMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxInstanceEntity> capturedInstanceSelectList(SandboxInstanceMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return captor.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxOperationEntity> capturedSelectOne(SandboxOperationMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(captor.capture());
        return captor.getValue();
    }

    private static String digest(char value) {
        return "sha256:" + String.valueOf(value).repeat(64);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxTemplateEntity> capturedConfigurationTemplateList(SandboxTemplateMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return captor.getValue();
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxProfileEntity> capturedConfigurationProfileList(SandboxProfileMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return captor.getValue();
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Wrapper<SandboxProviderRouteEntity> capturedConfigurationRouteList(SandboxProviderRouteMapper mapper) {
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(captor.capture());
        return captor.getValue();
    }
}
