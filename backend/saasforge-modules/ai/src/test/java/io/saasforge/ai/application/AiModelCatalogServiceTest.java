package io.saasforge.ai.application;

import io.saasforge.ai.autoconfigure.AiProperties;
import io.saasforge.ai.adapter.config.CatalogAiModelProfileRegistry;
import io.saasforge.ai.core.AiInputModality;
import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import io.saasforge.ai.core.AiModelProfileSettings;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiModelCatalogServiceTest {
    private static final Instant NOW = Instant.parse("2026-10-15T01:02:03Z");
    private final MemoryCatalog repository = new MemoryCatalog();
    private final AiProperties properties = properties();
    private final AiModelCatalogApplicationService service = new AiModelCatalogApplicationService(repository,
            properties, Clock.fixed(NOW, ZoneOffset.UTC));
    private final CatalogAiModelProfileRegistry registry = new CatalogAiModelProfileRegistry(repository, properties);

    @Test
    void gatewayImportIsGlobalEnabledAndIdempotentWithAppOverrides() {
        properties.setEnabled(true);
        properties.getOpenaiCompatible().setBaseUrl("https://gateway.example.test/v1");
        properties.getOpenaiCompatible().setProviderId(12L);
        var admin = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var platformAdmin = new SecurityContext(admin.tenantContext(), admin.appContext(), admin.actor(),
                Set.of("SUPER_ADMIN"), admin.permissionCodes(), admin.dataScopes(), "trace");
        service.create(admin, "same-code", settings("app-model"), true);

        String key = properties.gatewayModelCatalogKey().orElseThrow();
        var first = service.importGatewayModels(platformAdmin,
                new AiGatewayModelSource.Catalog(key, List.of("same-code", "org/another-model", "default", "deployment", "same-code")));
        var repeated = service.importGatewayModels(platformAdmin,
                new AiGatewayModelSource.Catalog(key, List.of("same-code", "org/another-model")));

        assertThat(first.imported()).isEqualTo(2);
        assertThat(first.skipped()).isEqualTo(2);
        assertThat(repeated.imported()).isZero();
        assertThat(repeated.skipped()).isEqualTo(2);
        assertThat(registry.resolve(1L, "same-code").modelName()).isEqualTo("app-model");
        var global = registry.resolve(2L, "same-code");
        assertThat(global.modelName()).isEqualTo("same-code");
        assertThat(global.maxInputTokens()).isEqualTo(16000);
        assertThat(global.maxOutputTokens()).isEqualTo(2000);
        assertThat(global.inputModalities()).containsExactly(AiInputModality.TEXT);
        assertThat(registry.listAvailable(2L)).extracting("modelName").contains("org/another-model");
        service.setEnabled(admin, "same-code", false, 0L);
        assertThatThrownBy(() -> registry.resolve(1L, "same-code")).hasMessageContaining("disabled");
        assertThat(registry.resolve(2L, "same-code")).isEqualTo(global);
        assertThat(repository.history).filteredOn(revision -> revision.profile().metadataScope() == MetadataScope.GLOBAL)
                .hasSize(2).allSatisfy(revision -> {
                    assertThat(revision.profile().appId()).isNull();
                    assertThat(revision.profile().gatewayKey()).isEqualTo(key);
                    assertThat(revision.action()).isEqualTo(AiModelProfileRevision.Action.CREATE);
                    assertThat(revision.actorId()).isEqualTo(admin.actor().actorId());
                    assertThat(revision.occurredAt()).isEqualTo(NOW);
                });
        assertThatThrownBy(() -> service.importGatewayModels(admin, new AiGatewayModelSource.Catalog(key, List.of("unauthorized"))))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        properties.getOpenaiCompatible().setBaseUrl("https://new-gateway.example.test/v1");
        assertThatThrownBy(() -> service.importGatewayModels(platformAdmin, new AiGatewayModelSource.Catalog(key, List.of("stale"))))
                .extracting("errorCode").isEqualTo("AI_MODEL_GATEWAY_UNAVAILABLE");
        assertThat(registry.listAvailable(2L)).extracting("modelName").containsExactly("deployment");
    }

    @Test
    void gatewayIdentifiersCannotCollideWithGeneratedCodes() {
        properties.setEnabled(true);
        properties.getOpenaiCompatible().setBaseUrl("https://gateway.example.test/v1");
        properties.getOpenaiCompatible().setProviderId(12L);
        var admin = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var platformAdmin = new SecurityContext(admin.tenantContext(), admin.appContext(), admin.actor(),
                Set.of("SUPER_ADMIN"), admin.permissionCodes(), admin.dataScopes(), "trace");
        var logicalName = "org/model";
        var literalName = "gateway-" + io.saasforge.common.crypto.Sha256Digests.framed(logicalName);
        var source = new AiGatewayModelSource.Catalog(properties.gatewayModelCatalogKey().orElseThrow(),
                List.of(logicalName, literalName));
        assertThat(service.importGatewayModels(platformAdmin, source).imported()).isEqualTo(2);
        assertThat(registry.listAvailable(2L)).extracting("modelName").contains(logicalName, literalName);
    }

    @Test
    void createsAppOwnedModelWithoutDeploymentEntryUsingTrustedActorAndRevision() {
        var created = service.create(context(1L, 101L, "ADMIN", PrincipalType.SYS_USER), "new", settings("gateway-model"), true);
        assertThat(created.appId()).isEqualTo(1L);
        assertThat(created.createdBy()).isEqualTo(77L);
        assertThat(created.updatedBy()).isEqualTo(77L);
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.versionNo()).isZero();
        assertThat(registry.resolve(1L, "new").modelName()).isEqualTo("gateway-model");
        assertThatThrownBy(() -> registry.resolve(2L, "new")).hasMessageContaining("unavailable");
        assertThat(service.revisions(context(1L, 101L, "ADMIN", PrincipalType.SYS_USER), "new", 1, 20).items())
                .singleElement().satisfies(revision -> {
                    assertThat(revision.actorId()).isEqualTo(77L);
                    assertThat(revision.action()).isEqualTo(AiModelProfileRevision.Action.CREATE);
                    assertThat(revision.profile()).isEqualTo(created);
                });
    }

    @Test
    void disabledAppShadowNeverFallsBackAndOtherAppKeepsDeploymentDefault() {
        service.create(context(1L, 101L, "ADMIN", PrincipalType.SYS_USER), "default", settings("managed"), true);
        service.setEnabled(context(1L, 101L, "ADMIN", PrincipalType.SYS_USER), "default", false, 0L);
        assertThatThrownBy(() -> registry.resolve(1L, "default")).hasMessageContaining("disabled");
        assertThat(registry.listAvailable(1L)).isEmpty();
        assertThat(registry.resolve(2L, "default").modelName()).isEqualTo("deployment");
        assertThat(registry.listAvailable(2L)).hasSize(1);
    }

    @Test
    void actualChangesAppendImmutableHistoryWhileNoOpAndStaleVersionCannotWrite() {
        var ctx = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var created = service.create(ctx, "model", settings("one"), true);
        assertThat(service.update(ctx, "model", settings("one"), true, 0L)).isEqualTo(created);
        assertThat(service.setEnabled(ctx, "model", true, 0L)).isEqualTo(created);
        var changed = service.update(ctx, "model", settings("two"), true, 0L);
        assertThat(changed.versionNo()).isEqualTo(1L);
        assertThat(changed.createdBy()).isEqualTo(created.createdBy());
        assertThat(changed.createdAt()).isEqualTo(created.createdAt());
        assertThatThrownBy(() -> service.update(ctx, "model", settings("three"), true, 0L))
                .extracting("errorCode").isEqualTo("AI_MODEL_VERSION_CONFLICT");
        assertThat(service.revisions(ctx, "model", 1, 20).items()).hasSize(2);
        assertThat(repository.history.getFirst().profile()).isEqualTo(created);
        assertThatThrownBy(() -> service.update(context(2L, 101L, "ADMIN", PrincipalType.SYS_USER),
                "model", settings("other"), true, 1L)).extracting("errorCode").isEqualTo("AI_MODEL_NOT_FOUND");
        assertThat(registry.resolve(1L, "model").modelName()).isEqualTo("two");
    }

    @Test
    void actualChangePreservesCreationFactsAndUsesCurrentAuthenticatedWriterAndClock() {
        var creator = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        service.create(creator, "model", settings("one"), true);
        var writer = new SecurityContext(creator.tenantContext(), creator.appContext(),
                new SecurityActor(PrincipalType.SYS_USER, 88L, "Second writer", "INTERNAL"), creator.roleCodes(),
                creator.permissionCodes(), creator.dataScopes(), "writer");
        var later = NOW.plusSeconds(10);
        var nextService = new AiModelCatalogApplicationService(repository, properties, Clock.fixed(later, ZoneOffset.UTC));
        var changed = nextService.update(writer, "model", settings("two"), true, 0L);
        assertThat(changed.createdBy()).isEqualTo(77L);
        assertThat(changed.updatedBy()).isEqualTo(88L);
        assertThat(changed.createdAt()).isEqualTo(NOW);
        assertThat(changed.updatedAt()).isEqualTo(later);
        assertThat(repository.history.getLast().actorId()).isEqualTo(88L);
        assertThat(repository.history.getLast().occurredAt()).isEqualTo(later);
    }

    @Test
    void managementIsAppWideAcrossTenantsAndSupportsSearchAndPagination() {
        var ctx = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        service.create(ctx, "a", settings("one"), true);
        service.create(ctx, "b", settings("two"), true);
        service.create(context(2L, 101L, "ADMIN", PrincipalType.SYS_USER), "c", settings("three"), true);
        var page = service.list(context(1L, 202L, "CUSTOMER", PrincipalType.SYS_USER), 2, 1, "");
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.items()).extracting(AiManagedModelProfile::code).containsExactly("b");
        assertThat(service.list(ctx, 1, 20, "TWO").items()).extracting(AiManagedModelProfile::code).containsExactly("b");
    }

    @Test
    void rejectsCustomerSystemApiKeyAndNonAdminBeforeMutating() {
        assertThatThrownBy(() -> service.create(context(1L, 101L, "ADMIN", PrincipalType.CUSTOMER), "x", settings("m"), true))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        assertThatThrownBy(() -> service.create(context(1L, 101L, "CUSTOMER", PrincipalType.SYS_USER), "x", settings("m"), true))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        var system = SecurityContext.systemExecution(new TenantContext(101L, "t", "ADMIN", "t", 0L),
                new AppContext(1L, "app", "app", 0L), "trace", "test:catalog");
        assertThatThrownBy(() -> service.create(system, "x", settings("m"), true))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        assertThat(repository.rows).isEmpty();
    }

    @Test
    void writePermissionCannotBypassDisablePermissionAndApiKeysCannotMaintainModels() {
        var full = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var created = service.create(full, "model", settings("one"), true);
        var writer = new SecurityContext(full.tenantContext(), full.appContext(), full.actor(), Set.of(),
                Set.of("ai:model:read", "ai:model:write"), full.dataScopes(), "writer");
        assertThatThrownBy(() -> service.update(writer, "model", settings("one"), false, 0L))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        var apiKey = new SecurityContext(full.tenantContext(), full.appContext(), full.actor(), full.roleCodes(),
                full.permissionCodes(), full.dataScopes(), null, Set.of(), Set.of(), "key",
                io.saasforge.security.AuthenticationMethod.API_KEY);
        assertThatThrownBy(() -> service.create(apiKey, "key-model", settings("key"), true))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");
        assertThat(repository.find(1L, "model")).contains(created);
        assertThat(repository.history).hasSize(1);
    }

    @Test
    void disabledCreationCannotShadowDeploymentDefaultWithoutDisablePermission() {
        var full = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var writer = new SecurityContext(full.tenantContext(), full.appContext(), full.actor(), Set.of(),
                Set.of("ai:model:read", "ai:model:write"), full.dataScopes(), "writer");

        assertThatThrownBy(() -> service.create(writer, "default", settings("managed"), false))
                .extracting("errorCode").isEqualTo("AI_MODEL_ACCESS_DENIED");

        assertThat(repository.find(1L, "default")).isEmpty();
        assertThat(repository.history).isEmpty();
        assertThat(registry.resolve(1L, "default").modelName()).isEqualTo("deployment");
    }

    @Test
    void writeOnlyAdminMayStillCreateEnabledModel() {
        var full = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        var writer = new SecurityContext(full.tenantContext(), full.appContext(), full.actor(), Set.of(),
                Set.of("ai:model:read", "ai:model:write"), full.dataScopes(), "writer");

        var created = service.create(writer, "new-model", settings("managed"), true);

        assertThat(created.enabled()).isTrue();
        assertThat(registry.resolve(1L, "new-model").modelName()).isEqualTo("managed");
    }

    @Test
    void authorizedDisabledCreationKeepsAuditedAppTombstoneWithoutAffectingOtherApps() {
        var full = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);

        var created = service.create(full, "default", settings("managed"), false);

        assertThat(created.enabled()).isFalse();
        assertThat(created.createdBy()).isEqualTo(full.actor().actorId());
        assertThat(repository.history).singleElement().satisfies(revision -> {
            assertThat(revision.action()).isEqualTo(AiModelProfileRevision.Action.CREATE);
            assertThat(revision.actorId()).isEqualTo(full.actor().actorId());
            assertThat(revision.profile()).isEqualTo(created);
        });
        assertThatThrownBy(() -> registry.resolve(1L, "default")).hasMessageContaining("disabled");
        assertThat(registry.resolve(2L, "default").modelName()).isEqualTo("deployment");
    }

    @Test
    void managementRemainsAvailableWithoutGatewayWhileEffectiveDirectoryIsEmpty() {
        var ctx = context(1L, 101L, "ADMIN", PrincipalType.SYS_USER);
        service.create(ctx, "model", settings("one"), true);
        properties.setProvider(null);
        assertThat(service.list(ctx, 1, 20, null).items()).hasSize(1);
        org.assertj.core.api.Assertions.assertThatCode(() -> registry.listAvailable(1L)).doesNotThrowAnyException();
        assertThat(registry.listAvailable(1L)).isEmpty();
        assertThatThrownBy(() -> registry.resolve(1L, "model")).hasMessageContaining("unavailable");
    }

    @Test
    void rejectsMissingAppAndInvalidInputPolicy() {
        assertThatThrownBy(() -> registry.listAvailable(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiModelProfileSettings("m", 100, 10, Set.of(AiInputModality.IMAGE), 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list(context(1L, 101L, "ADMIN", PrincipalType.SYS_USER), 1, 101, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    static AiModelProfileSettings settings(String model) {
        return new AiModelProfileSettings(model, 16000, 2000, Set.of(AiInputModality.TEXT), 4096, 8192);
    }

    static AiProperties properties() {
        var properties = new AiProperties();
        properties.setProvider("gateway");
        var profile = new AiProperties.ModelProfile();
        profile.setModel("deployment"); profile.setMaxInputTokens(16000); profile.setMaxOutputTokens(2000);
        properties.getModelProfiles().put("default", profile);
        return properties;
    }

    static SecurityContext context(Long appId, Long tenantId, String tenantType, PrincipalType type) {
        return new SecurityContext(new TenantContext(tenantId, "t", tenantType, "tenant", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L), new SecurityActor(type, 77L, "actor", type == PrincipalType.SYS_USER ? "INTERNAL" : null),
                Set.of(), Set.of("ai:model:read", "ai:model:write", "ai:model:disable"),
                List.of(new SecurityDataScope("ai:model", DataScopeType.ALL, null)), "trace");
    }

    static final class MemoryCatalog implements AiModelProfileCatalogRepository {
        final Map<String, AiManagedModelProfile> rows = new LinkedHashMap<>();
        final List<AiModelProfileRevision> history = new ArrayList<>();
        final Map<String, AiManagedModelProfile> gatewayRows = new LinkedHashMap<>();
        @Override public Optional<AiManagedModelProfile> findGlobalGatewayModel(String key, String code) {
            return Optional.ofNullable(gatewayRows.get(key + ":" + code));
        }
        @Override public List<AiManagedModelProfile> listGlobalGatewayModels(String key) {
            return gatewayRows.values().stream().filter(row -> key.equals(row.gatewayKey())).toList();
        }
        @Override public List<AiManagedModelProfile> pageGlobalGatewayModels(String key, long offset, int limit) {
            return listGlobalGatewayModels(key).stream().skip(offset).limit(limit).toList();
        }
        @Override public long countGlobalGatewayModels(String key) { return listGlobalGatewayModels(key).size(); }
        @Override public boolean insertGlobalGatewayModelIfAbsent(AiManagedModelProfile row, AiModelProfileRevision revision) {
            if (gatewayRows.putIfAbsent(row.gatewayKey() + ":" + row.code(), row) != null) return false;
            history.add(revision);
            return true;
        }
        @Override public Optional<AiManagedModelProfile> find(Long appId, String code) { return Optional.ofNullable(rows.get(appId + ":" + code)); }
        @Override public List<AiManagedModelProfile> list(Long appId) { return rows.values().stream().filter(p -> p.appId().equals(appId)).toList(); }
        @Override public void insert(AiManagedModelProfile profile, AiModelProfileRevision revision) {
            if (rows.putIfAbsent(profile.appId() + ":" + profile.code(), profile) != null) throw new org.springframework.dao.DuplicateKeyException("duplicate");
            history.add(revision);
        }
        @Override public boolean update(long expectedVersionNo, AiManagedModelProfile profile, AiModelProfileRevision revision) {
            var key = profile.appId() + ":" + profile.code();
            if (rows.get(key).versionNo() != expectedVersionNo) return false;
            rows.put(key, profile); history.add(revision); return true;
        }
        @Override public List<AiManagedModelProfile> search(Long appId,String query,long offset,int limit) {
            return list(appId).stream().filter(p -> p.code().toLowerCase().contains(query) || p.settings().modelName().toLowerCase().contains(query))
                    .sorted(java.util.Comparator.comparing(AiManagedModelProfile::code)).skip(offset).limit(limit).toList();
        }
        @Override public long count(Long appId,String query) { return search(appId,query,0,Integer.MAX_VALUE).size(); }
        @Override public long revisionCount(Long appId,String code) { return revisions(appId,code,0,Integer.MAX_VALUE).size(); }
        @Override public List<AiModelProfileRevision> revisions(Long appId, String code,long offset,int limit) {
            return history.stream().filter(r -> appId.equals(r.profile().appId()) && r.profile().code().equals(code))
                    .sorted(java.util.Comparator.comparing((AiModelProfileRevision r) -> r.profile().versionNo()).reversed()).skip(offset).limit(limit).toList();
        }
    }
}
