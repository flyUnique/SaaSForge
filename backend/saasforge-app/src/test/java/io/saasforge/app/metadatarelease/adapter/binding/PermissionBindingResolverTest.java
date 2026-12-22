package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PermissionBindingResolverTest {
    private final IamPermissionBindingCatalog catalog = mock(IamPermissionBindingCatalog.class);
    private final ReleaseAccess access = access();
    private final NativeMetadataOwner appOwner = new NativeMetadataOwner(MetadataScope.APP, 21L, null);
    private final EnvironmentRequirement requirement = requirement();

    @Test
    void permissionBindingsRetainExactOwnerAndInvalidateNativeDefinitionChanges() {
        var definition = definition(appOwner, "ACTIVE", Instant.EPOCH);
        when(catalog.findExact(appOwner, "query:read")).thenReturn(Optional.of(definition));
        var resolver = new PermissionBindingResolver(catalog);
        var reference = new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, appOwner, "query:read");
        var binding = resolver.resolve(BindingScopes.tenant(access), requirement, reference);
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isTrue();
        when(catalog.findExact(appOwner, "query:read")).thenReturn(Optional.of(definition(appOwner, "DISABLED", Instant.EPOCH.plusSeconds(1))));
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void sameCodeInAnotherAppOrTenantDoesNotFallbackToVisibleGlobalPermission() {
        var resolver = new PermissionBindingResolver(catalog);
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                new NativeMetadataOwner(MetadataScope.APP, 99L, null), "query:read"))).hasMessage("RELEASE_TARGET_PERMISSION_OWNER_INVALID");
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                new NativeMetadataOwner(MetadataScope.TENANT, 21L, 99L), "query:read"))).hasMessage("RELEASE_TARGET_PERMISSION_OWNER_INVALID");
        when(catalog.findExact(appOwner, "query:read")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement, new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                appOwner, "query:read"))).hasMessage("RELEASE_TARGET_PERMISSION_UNAVAILABLE");
    }

    @Test
    void nativePageFiltersIncompatibleActionsWithoutLosingItsNextPosition() {
        when(catalog.pageVisible(21L, 11L, 0, 1, "")).thenReturn(List.of(new IamPermissionBindingCatalog.Definition(appOwner,
                41L, "query:delete", "Delete", "query", "delete", "BUTTON", "ACTIVE", false, "FORBIDDEN", Instant.EPOCH)));
        var page = new PermissionBindingResolver(catalog).candidates(BindingScopes.tenant(access), requirement, new CandidateQuery(0, 1, ""));
        assertThat(page.items()).isEmpty(); assertThat(page.nextOffset()).isEqualTo(1);
    }

    private static IamPermissionBindingCatalog.Definition definition(NativeMetadataOwner owner, String status, Instant updated) {
        return new IamPermissionBindingCatalog.Definition(owner, 41L, "query:read", "Read", "query", "read", "BUTTON", status, false, "FORBIDDEN", updated);
    }
    private static EnvironmentRequirement requirement() {
        String json = "{\"schemaVersion\":1,\"resourceCode\":\"query\",\"actionCode\":\"read\",\"permissionType\":\"BUTTON\"}";
        return new EnvironmentRequirement("permission", "PERMISSION", json, new PortableArtifactJson().digest(json));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
