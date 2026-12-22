package io.saasforge.metadatarelease.core.model;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BindingScopeTest {
    @Test
    void dependenciesPermitGlobalAndSameAppButNeverAnotherAppsSharedResource() {
        var binding = binding(new NativeMetadataOwner(MetadataScope.APP, 101L, null));
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.APP, 101L, null))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.APP, 102L, null))).isFalse();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.TENANT, 101L, 9L))).isFalse();
        assertThatThrownBy(() -> binding(new NativeMetadataOwner(MetadataScope.APP, 102L, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tenantDependencyRequiresTheExactOwnerTenantAndApp() {
        var binding = binding(new NativeMetadataOwner(MetadataScope.TENANT, 101L, 9L));
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.APP, 101L, null))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.TENANT, 101L, 9L))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.TENANT, 101L, 10L))).isFalse();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.TENANT, 102L, 9L))).isFalse();
    }

    @Test
    void globalResourceCannotAcquireAppOrTenantDependenciesFromItsOperator() {
        var binding = binding(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null))).isTrue();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.APP, 101L, null))).isFalse();
        assertThat(binding.allows(new NativeMetadataOwner(MetadataScope.TENANT, 101L, 9L))).isFalse();
    }

    private static BindingScope binding(NativeMetadataOwner owner) {
        var context = new SecurityContext(new TenantContext(9L, "t", "ADMIN", "Tenant", 1),
                new AppContext(101L, "app", "App", 1), new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "test");
        var access = new ReleaseAccess(101L, "app", 9L, new ReleaseActor(PrincipalType.SYS_USER, 42L, null), context);
        return new BindingScope(access, owner, "metadata-release:binding:read");
    }
}
