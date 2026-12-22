package io.saasforge.cache.adapter.metadata;

import io.saasforge.cache.core.CachePolicyScope;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CachePolicyMetadataScopeTest {
    @Test void runtimeDeclarationPreservesActualGlobalAndAppOwnershipWithoutCreatingRouting() {
        var support=new CachePolicyMetadataSchema(new io.saasforge.metadatachange.core.MetadataSnapshotCodec()).runtimeSupport();
        org.assertj.core.api.Assertions.assertThat(support.scopes()).containsExactlyInAnyOrder(MetadataScope.APP,MetadataScope.GLOBAL);
        org.assertj.core.api.Assertions.assertThat(support.genericFollowSupported()).isFalse();
        org.assertj.core.api.Assertions.assertThat(support.nativeAuthority()).isEqualTo("CACHE_POLICY_CURRENT_REVISION");
    }
    @Test void globalPolicyUsesExplicitSuperAdministratorAuthorityInsteadOfTenantLabel() {
        var access = new CachePolicyMetadataAccessPolicy((context, request) -> PermissionDecision.allowed());
        var normal = new SecurityContext(new TenantContext(9L, "t", "PLATFORM", "Tenant", 1),
                new AppContext(2L, "app", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of("cache:policy:read"), List.of(), "test");
        var global = new MetadataIdentity(MetadataScope.GLOBAL, null, "CACHE_POLICY", "same");
        assertThatThrownBy(() -> access.requireRead(normal, global)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        var administrator = new SecurityContext(new TenantContext(9L, "t", "ADMIN", "Tenant", 1), normal.appContext(), normal.actor(),
                Set.of("SUPER_ADMIN"), Set.of("cache:policy:read"), List.of(), "test");
        access.requireRead(administrator, global);
    }
    @Test void policyReadRejectsUnsupportedPrivateScopeEvenWithAllPermissions() {
        var access = new CachePolicyMetadataAccessPolicy((context, request) -> PermissionDecision.allowed());
        var context = new SecurityContext(new TenantContext(9L, "t", "PLATFORM", "Tenant", 1),
                new AppContext(2L, "app", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
        var privateIdentity = new MetadataIdentity(MetadataScope.TENANT, 2L, 9L, "CACHE_POLICY", "same");
        assertThatThrownBy(() -> access.requireRead(context, privateIdentity))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> access.requireWrite(context, privateIdentity))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> CachePolicyScope.from(context, MetadataScope.TENANT))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
