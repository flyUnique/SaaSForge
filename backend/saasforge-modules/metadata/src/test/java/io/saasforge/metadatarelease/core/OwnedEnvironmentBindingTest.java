package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OwnedEnvironmentBindingTest {
    @Test void selectedTenantUsesNativeAuthorityWithoutReplacingTheOriginalCaller() {
        var authorization = mock(MetadataOwnerAuthorizationPort.class);
        var resolver = mock(EnvironmentBindingResolver.class);
        when(resolver.kind()).thenReturn(BindingValue.Kind.TENANT);
        when(resolver.requiredPermissions()).thenReturn(Set.of("native:resource:read"));
        var registry = new EnvironmentBindingRegistry(List.of(resolver), authorization);
        var access = TypedEnvironmentBindingTest.access();
        var targetOwner = new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), 17L);
        var scope = new BindingScope(access, targetOwner, EnvironmentBindingService.BIND_PERMISSION);
        var value = new BindingValue.Tenant(19L);
        var target = new ResolvedBinding(value, "native-1", "a".repeat(64));
        when(resolver.resolve(scope, TypedEnvironmentBindingTest.requirement(), value)).thenReturn(target);
        assertThat(registry.resolve(scope, TypedEnvironmentBindingTest.requirement(), value)).isEqualTo(target);
        verify(authorization).requireAllowed(access.securityContext(), targetOwner, EnvironmentBindingService.BIND_PERMISSION);
        verify(authorization).requireAllowed(access.securityContext(), targetOwner, "native:resource:read");
        assertThat(scope.access()).isSameAs(access);
        assertThat(scope.access().securityContext().tenantId()).isEqualTo(11L);
        assertThat(scope.resourceTenantId()).isEqualTo(17L);
        assertThat(new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), EnvironmentBindingService.BIND_PERMISSION).resourceTenantId()).isNull();
    }

    @Test void revokedTargetPermissionBlocksTheResolverBeforeCandidateOrExternalReads() {
        var authorization = mock(MetadataOwnerAuthorizationPort.class);
        var resolver = mock(EnvironmentBindingResolver.class);
        when(resolver.kind()).thenReturn(BindingValue.Kind.TENANT);
        when(resolver.requiredPermissions()).thenReturn(Set.of());
        var registry = new EnvironmentBindingRegistry(List.of(resolver), authorization);
        var access = TypedEnvironmentBindingTest.access();
        var scope = new BindingScope(access, new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), 17L), EnvironmentBindingService.BIND_PERMISSION);
        doThrow(new IllegalArgumentException("METADATA_OWNER_ACCESS_DENIED")).when(authorization)
                .requireAllowed(access.securityContext(), scope.owner(), EnvironmentBindingService.BIND_PERMISSION);
        assertThatThrownBy(() -> registry.resolve(scope, TypedEnvironmentBindingTest.requirement(), new BindingValue.Tenant(17L)))
                .hasMessage("METADATA_OWNER_ACCESS_DENIED");
        verify(resolver, org.mockito.Mockito.never()).resolve(any(), any(), any());
    }

    @Test void explicitOwnerVisibilityNeverUsesTheOperationTenantAsFallback() {
        var access = TypedEnvironmentBindingTest.access();
        var tenant = new BindingScope(access, new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), 17L), EnvironmentBindingService.BIND_PERMISSION);
        assertThat(tenant.allows(new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), 11L))).isFalse();
        assertThat(tenant.allows(new NativeMetadataOwner(MetadataScope.TENANT, access.appId(), 17L))).isTrue();
        assertThat(tenant.allows(new NativeMetadataOwner(MetadataScope.APP, access.appId(), null))).isTrue();
        assertThatThrownBy(() -> new BindingScope(access, new NativeMetadataOwner(MetadataScope.APP, 99L, null), EnvironmentBindingService.BIND_PERMISSION))
                .hasMessage("RELEASE_BINDING_OWNER_APP_MISMATCH");
    }
}
