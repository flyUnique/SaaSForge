package io.saasforge.credential.core;

import io.saasforge.credential.adapter.crypto.CredentialMaterialCodec;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialQuery;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialStatus;
import io.saasforge.credential.core.service.CreateCredentialCommand;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.RotateCredentialCommand;
import io.saasforge.credential.testsupport.MemoryCredentialRepository;
import io.saasforge.credential.testsupport.CredentialTestContexts;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CredentialManagementServiceTest {
    private static final Instant NOW = Instant.parse("2026-11-06T00:00:00Z");
    private final CredentialScope scope = new CredentialScope(10L, 20L);
    private final MemoryCredentialRepository repository = new MemoryCredentialRepository();
    private final KeyringCredentialCipher cipher = new KeyringCredentialCipher(Map.of("v1", new byte[32]), "v1");
    private final CredentialMaterialCodec codec = new CredentialMaterialCodec(new JsonMapper());
    private final AtomicLong ids = new AtomicLong(300);
    private final CredentialManagementService service = new CredentialManagementService(repository, cipher, codec,
            MemoryCredentialRepository.directTransactions(), ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(Clock.fixed(NOW, ZoneOffset.UTC))));

    @Test
    void storesOnlyCiphertextAndDerivesTheMaintainerFromTrustedContext() {
        var result = service.create(CredentialTestContexts.user(scope), command(scope));
        assertThat(result.createdBy().id()).isEqualTo(101L);
        assertThat(result.currentVersion()).isEqualTo(1L);
        var stored = repository.secret(scope, result.id(), 1L).orElseThrow();
        assertThat(stored.envelope().ciphertext()).doesNotContain("sentinel-secret");
        assertThat(codec.decode(result.kind(), cipher.decrypt(scope, result.id(), 1L, result.kind().name(),
                CredentialPurpose.LONG_TERM, stored.envelope())))
                .isEqualTo(new CredentialMaterial.ApiKey("sentinel-secret"));
        assertThat(repository.actions(scope, result.id())).hasSize(1);
        assertThat(result.toString()).doesNotContain("sentinel-secret");
    }

    @Test
    void controlledImportPreservesOnlyTheActualCurrentVersionAndItsSystemSource() {
        var user = CredentialTestContexts.user(scope);
        var system = io.saasforge.security.SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "upgrade-test", "credential-upgrade:controlled-test");
        var imported = service.importCurrent(system, command(scope), 7);
        assertThat(imported.currentVersion()).isEqualTo(7);
        assertThat(repository.versions(scope, imported.id())).extracting(io.saasforge.credential.core.model.CredentialVersion::materialVersion).containsExactly(7L);
        assertThat(repository.secret(scope, imported.id(), 1L)).isEmpty();
        assertThat(imported.createdBy().type()).isEqualTo(io.saasforge.security.PrincipalType.SYSTEM);
        assertThat(imported.createdBy().id()).isNull();
        assertThat(imported.createdBy().executionReference()).isEqualTo("credential-upgrade:controlled-test");
        assertThat(repository.actions(scope, imported.id())).singleElement().satisfies(action -> {
            assertThat(action.type()).isEqualTo(io.saasforge.credential.core.model.CredentialActionType.IMPORT);
            assertThat(action.fromMaterialVersion()).isNull(); assertThat(action.toMaterialVersion()).isEqualTo(7);
        });
    }

    @Test
    void controlledImportRejectsInteractiveActorsScopeMismatchAndNonpositiveVersions() {
        var user = CredentialTestContexts.user(scope);
        assertThatThrownBy(() -> service.importCurrent(user, command(scope), 7)).isInstanceOf(IllegalArgumentException.class);
        var system = io.saasforge.security.SecurityContext.systemExecution(user.tenantContext(), user.appContext(), "upgrade-test", "credential-upgrade:controlled-test");
        assertThatThrownBy(() -> service.importCurrent(system, command(new CredentialScope(11L, 20L)), 7)).hasMessageContaining("CREDENTIAL_SCOPE_MISMATCH");
        assertThatThrownBy(() -> service.importCurrent(system, command(scope), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(repository.findByCode(scope, "same-code")).isEmpty();
    }

    @Test
    void rejectsMissingSessionScopeMismatchAndMissingWritePermissionBeforeStorage() {
        assertThatThrownBy(() -> service.create(CredentialTestContexts.user(scope).withSessionId(null), command(scope)))
                .hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        assertThatThrownBy(() -> service.create(CredentialTestContexts.user(new CredentialScope(11L, 20L)), command(scope)))
                .hasMessageContaining("CREDENTIAL_SCOPE_MISMATCH");
        assertThatThrownBy(() -> service.create(CredentialTestContexts.readOnly(scope), command(scope)))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThat(repository.findByCode(scope, "same-code")).isEmpty();
    }

    @Test
    void isolatesSameCodeAcrossBothOwnershipDimensions() {
        var first = service.create(CredentialTestContexts.user(scope), command(scope));
        var otherApp = new CredentialScope(11L, 20L);
        var otherTenant = new CredentialScope(10L, 21L);
        service.create(CredentialTestContexts.user(otherApp), command(otherApp));
        service.create(CredentialTestContexts.user(otherTenant), command(otherTenant));
        assertThat(repository.find(otherApp, first.id())).isEmpty();
        assertThat(repository.find(otherTenant, first.id())).isEmpty();
        assertThatThrownBy(() -> service.create(CredentialTestContexts.user(scope), command(scope)))
                .hasMessageContaining("CREDENTIAL_CODE_EXISTS");
    }

    @Test
    void appManagementRequiresCurrentAppAdminSessionAndAppPermissions() {
        var app = CredentialScope.app(10L);
        var appPermissions = Set.of("credential:app-record:write", "credential:app-record:read");
        var admin = CredentialTestContexts.admin(10L, false, appPermissions);
        var first = service.create(admin, command(app));
        assertThat(service.get(admin, app, first.id())).isEqualTo(first);
        var query = new CredentialQuery(app, null, null, null, 1, 20);
        assertThat(service.page(admin, query).items()).containsExactly(first);
        assertThatThrownBy(() -> service.page(query)).hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        assertThatThrownBy(() -> service.get(app, first.id())).hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        assertThatThrownBy(() -> service.get(CredentialTestContexts.admin(10L, false, Set.of()), app, first.id()))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThatThrownBy(() -> service.create(CredentialTestContexts.admin(11L, false, appPermissions), command(app)))
                .hasMessageContaining("CREDENTIAL_SCOPE_MISMATCH");
        assertThatThrownBy(() -> service.create(CredentialTestContexts.user(scope), command(app)))
                .hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        assertThatThrownBy(() -> service.create(CredentialTestContexts.admin(10L, false, Set.of("credential:record:write")), command(app)))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        assertThatThrownBy(() -> service.rotate(admin, new RotateCredentialCommand(app, first.id(), 0,
                new CredentialMaterial.ApiKey("replacement"), null))).hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
    }

    @Test
    void platformManagementRequiresAdminAndSuperAdminAndRejectsSharedOAuth() {
        var global = CredentialScope.global();
        var platformPermissions = Set.of("credential:platform-record:*");
        var admin = CredentialTestContexts.admin(10L, false, platformPermissions);
        var superAdmin = CredentialTestContexts.admin(10L, true, platformPermissions);
        var tenantUser = CredentialTestContexts.user(scope);
        var tenantSuperAdmin = new SecurityContext(tenantUser.tenantContext(), tenantUser.appContext(), tenantUser.actor(),
                Set.of(SecurityRoles.SUPER_ADMIN), platformPermissions, List.of(), "credential-test").withSessionId(901L);
        assertThatThrownBy(() -> service.create(admin, command(global))).hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        assertThatThrownBy(() -> service.create(tenantSuperAdmin, command(global)))
                .hasMessageContaining("CREDENTIAL_MAINTAINER_REQUIRED");
        var created = service.create(superAdmin, command(global));
        assertThat(created.scope()).isEqualTo(global);
        assertThat(created.createdBy().id()).isEqualTo(101L);
        var oauth = new CredentialMaterial.OAuth2Client(CredentialMaterial.ClientAuthentication.NONE, null, null);
        for (var owner : List.of(CredentialScope.app(10L), global)) {
            assertThatThrownBy(() -> service.create(superAdmin, new CreateCredentialCommand(owner,
                    "oauth", "OAuth client", oauth, null))).hasMessageContaining("CREDENTIAL_OAUTH_TENANT_REQUIRED");
        }
    }

    @Test
    void rejectsInconsistentExplicitOwnerCoordinates() {
        assertThatThrownBy(() -> new CredentialScope(MetadataScope.GLOBAL, 10L, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialScope(MetadataScope.APP, 10L, 20L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CredentialScope(10L, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CredentialScope.app(0L)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rotationKeepsCreationFactsAndRejectsAStaleCas() {
        var first = service.create(CredentialTestContexts.user(scope), command(scope));
        var updated = service.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(
                scope, first.id(), first.versionNo(), new CredentialMaterial.ApiKey("rotated-secret"), null));
        assertThat(updated.currentVersion()).isEqualTo(2L);
        assertThat(updated.createdBy()).isEqualTo(first.createdBy());
        assertThat(updated.createdAt()).isEqualTo(first.createdAt());
        assertThat(repository.versions(scope, first.id())).extracting(v -> v.materialVersion()).containsExactly(1L, 2L);
        assertThatThrownBy(() -> service.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(
                scope, first.id(), first.versionNo(), new CredentialMaterial.ApiKey("stale-secret"), null)))
                .hasMessageContaining("CREDENTIAL_CONFLICT");
        assertThat(repository.versions(scope, first.id())).hasSize(2);
    }

    @Test
    void noOpMetadataUpdateDoesNotBumpCasOrAppendAnAction() {
        var first = service.create(CredentialTestContexts.user(scope), command(scope));
        var unchanged = service.rename(CredentialTestContexts.user(scope), scope, first.id(), first.versionNo(), first.name());
        assertThat(unchanged.versionNo()).isEqualTo(first.versionNo());
        assertThat(repository.actions(scope, first.id())).hasSize(1);
        var renamed = service.rename(CredentialTestContexts.user(scope), scope, first.id(), first.versionNo(), "Renamed");
        assertThat(renamed.versionNo()).isEqualTo(first.versionNo() + 1);
        assertThat(renamed.currentVersion()).isEqualTo(1L);
    }

    @Test
    void revokedCredentialCannotBeReactivatedOrRotated() {
        var first = service.create(CredentialTestContexts.user(scope), command(scope));
        var revoked = service.changeStatus(CredentialTestContexts.user(scope), scope, first.id(),
                first.versionNo(), CredentialStatus.REVOKED);
        assertThatThrownBy(() -> service.changeStatus(CredentialTestContexts.user(scope), scope, first.id(),
                revoked.versionNo(), CredentialStatus.ACTIVE)).hasMessageContaining("CREDENTIAL_REVOKED");
        assertThatThrownBy(() -> service.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(
                scope, first.id(), revoked.versionNo(), new CredentialMaterial.ApiKey("forbidden"), null)))
                .hasMessageContaining("CREDENTIAL_REVOKED");
    }

    @Test
    void rejectsReplacingTheMaterialWithAnotherKind() {
        var first = service.create(CredentialTestContexts.user(scope), command(scope));
        assertThatThrownBy(() -> service.rotate(CredentialTestContexts.user(scope), new RotateCredentialCommand(
                scope, first.id(), first.versionNo(), new CredentialMaterial.BearerToken("token", null), null)))
                .hasMessageContaining("CREDENTIAL_KIND_MISMATCH");
    }

    private static CreateCredentialCommand command(CredentialScope targetScope) {
        return new CreateCredentialCommand(targetScope, "same-code", "Partner API",
                new CredentialMaterial.ApiKey("sentinel-secret"), null);
    }
}
