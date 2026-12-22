package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DataScopeBindingResolverTest {
    private final io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization = org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
    private final DataScopeBindingResolver resolver = new DataScopeBindingResolver(authorization);
    @org.junit.jupiter.api.BeforeEach void nativeAuthority() {
        org.mockito.Mockito.when(authorization.hasDataScope(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.any()))
                .thenAnswer(call -> call.getArgument(0,SecurityContext.class).hasDataScope(call.getArgument(2),call.getArgument(3)));
    }
    private final EnvironmentRequirement requirement = requirement();
    private final BindingValue.PermissionReference self = new BindingValue.PermissionReference(BindingValue.Kind.DATA_SCOPE,
            new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "SELF");

    @Test
    void registeredNativeScopeTypesAreFilteredByTheCurrentResourceAuthority() {
        var candidates = resolver.candidates(BindingScopes.app(access(DataScopeType.SELF)), requirement, new CandidateQuery(0, 20, "")).items();
        assertThat(candidates).singleElement().satisfies(c -> assertThat(c.value()).isEqualTo(self));
        assertThat(resolver.resolve(BindingScopes.app(access(DataScopeType.SELF)), requirement, self).value()).isEqualTo(self);
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(DataScopeType.SELF)), requirement, new BindingValue.PermissionReference(
                BindingValue.Kind.DATA_SCOPE, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "ALL")))
                .hasMessage("RELEASE_TARGET_DATA_SCOPE_DENIED");
    }

    @Test
    void currentAuthorityRevocationInvalidatesPreviouslyResolvedScope() {
        var binding = resolver.resolve(BindingScopes.app(access(DataScopeType.SELF)), requirement, self);
        assertThat(resolver.revalidate(BindingScopes.app(access(DataScopeType.ASSIGNED)), requirement, binding).valid()).isFalse();
    }

    @Test
    void arbitraryDataScopeIdsAndAppOwnerCannotMasqueradeAsARegisteredScopeType() {
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(DataScopeType.ALL)), requirement,
                new BindingValue.PermissionReference(BindingValue.Kind.DATA_SCOPE, new NativeMetadataOwner(MetadataScope.APP, 21L, null), "SELF")))
                .hasMessage("RELEASE_TARGET_DATA_SCOPE_OWNER_INVALID");
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access(DataScopeType.ALL)), requirement,
                new BindingValue.PermissionReference(BindingValue.Kind.DATA_SCOPE, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "999")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static EnvironmentRequirement requirement() {
        String json = "{\"schemaVersion\":1,\"resourceCode\":\"query\",\"allowedScopeTypes\":[\"ALL\",\"SELF\"]}";
        return new EnvironmentRequirement("data-scope", "DATA_SCOPE", json, new PortableArtifactJson().digest(json));
    }
    private static ReleaseAccess access(DataScopeType scope) {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("iam:role:read"), List.of(new SecurityDataScope("query", scope, null)), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
