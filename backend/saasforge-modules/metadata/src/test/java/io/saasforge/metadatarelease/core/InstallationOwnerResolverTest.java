package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InstallationOwnerResolverTest {
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final MetadataOwnerAuthorizationPort authorization = mock(MetadataOwnerAuthorizationPort.class);
    private final EnvironmentBindingRegistry registry = mock(EnvironmentBindingRegistry.class);
    private final InstallationOwnerResolver resolver = new InstallationOwnerResolver(authorization,registry);
    private final ReleaseAccess access = access();

    @Test void exactTenantBindingRevalidatesNativeAuthorityWhilePreservingOriginalCaller() {
        var key = new ArtifactKey("WORKFLOW_TEMPLATE","TENANT","app-a","source-tenant","workflow");
        var requirement = InstallationOwnerResolver.tenantRequirement(key);
        var artifact = artifact(key,List.of(requirement));
        var resolved = new ResolvedBinding(new BindingValue.Tenant(9L),"grant-1","b".repeat(64));
        var snapshot = new BindingSnapshot(101L,1,requirement.logicalKey(),resolved,"c".repeat(64));
        when(registry.revalidate(new io.saasforge.metadatarelease.core.model.BindingScope(access,new NativeMetadataOwner(MetadataScope.APP,11L,null),ReleasePreflightService.INSTALL_PERMISSION),requirement,resolved)).thenReturn(new ValidationReport(List.of(),"d".repeat(64)));
        assertThat(resolver.resolve(access,artifact,Map.of(requirement.logicalKey(),snapshot))).isEqualTo(new NativeMetadataOwner(MetadataScope.TENANT,11L,9L));
        verify(authorization).requireAllowed(access.securityContext(),new NativeMetadataOwner(MetadataScope.TENANT,11L,9L),ReleasePreflightService.INSTALL_PERMISSION);
        assertThat(access.operationTenantId()).isEqualTo(7L);
        assertThat(access.securityContext().tenantId()).isEqualTo(7L);
        when(registry.revalidate(new io.saasforge.metadatarelease.core.model.BindingScope(access,new NativeMetadataOwner(MetadataScope.APP,11L,null),ReleasePreflightService.INSTALL_PERMISSION),requirement,resolved)).thenReturn(new ValidationReport(List.of(new ValidationIssue("REVOKED","owner","$.owner")),"d".repeat(64)));
        assertThatThrownBy(() -> resolver.resolve(access,artifact,Map.of(requirement.logicalKey(),snapshot))).hasMessage("RELEASE_TARGET_OWNER_BINDING_CHANGED");
    }

    @Test void absentOrUnrelatedTenantBindingDoesNotFallBackToTheSessionTenant() {
        var key = new ArtifactKey("WORKFLOW_TEMPLATE","TENANT","app-a","source-tenant","workflow");
        var requirement = InstallationOwnerResolver.tenantRequirement(key);
        assertThatThrownBy(() -> resolver.resolve(access,artifact(key,List.of(requirement)),Map.of()))
                .hasMessage("RELEASE_TARGET_OWNER_BINDING_REQUIRED");
        assertThatThrownBy(() -> resolver.resolve(access,artifact(key,List.of()),Map.of()))
                .hasMessage("RELEASE_TARGET_OWNER_REQUIREMENT_MISSING");
        verifyNoInteractions(authorization,registry);
    }

    @Test void appAndGlobalOwnersUseSeparateContractsAndNeverAcceptAnotherApp() {
        var app = new ArtifactKey("CACHE_POLICY","APP","app-a",null,"cache");
        assertThat(resolver.resolve(access,artifact(app,List.of()),Map.of())).isEqualTo(new NativeMetadataOwner(MetadataScope.APP,11L,null));
        verify(authorization).requireAllowed(access.securityContext(),new NativeMetadataOwner(MetadataScope.APP,11L,null),ReleasePreflightService.INSTALL_PERMISSION);
        var other = new ArtifactKey("CACHE_POLICY","APP","app-b",null,"cache");
        assertThatThrownBy(() -> resolver.resolve(access,artifact(other,List.of()),Map.of())).hasMessage("RELEASE_APP_SCOPE_MISMATCH");
        var global = new ArtifactKey("CACHE_POLICY","GLOBAL",null,null,"cache");
        assertThatThrownBy(() -> resolver.resolve(access,artifact(global,List.of()),Map.of())).hasMessage("RELEASE_GLOBAL_OWNER_DENIED");
    }

    private PortableArtifact artifact(ArtifactKey key,List<io.saasforge.metadatarelease.core.model.EnvironmentRequirement> requirements) {
        var digest = json.artifactDigest(key,"source","1",1,"{}",List.of(),requirements,List.of(),List.of());
        return new PortableArtifact(new ArtifactRef(key,"source","1",digest),1,"{}",List.of(),requirements,List.of(),List.of());
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(7L,"ops","ORGANIZATION","Ops",1L),new AppContext(11L,"app-a","App",1L),
                new SecurityActor(PrincipalType.SYS_USER,31L,"User","INTERNAL"),Set.of(),Set.of(ReleasePreflightService.INSTALL_PERMISSION),List.of(),"trace");
        return new ReleaseAccess(11L,"app-a",7L,new ReleaseActor(PrincipalType.SYS_USER,31L,null),context);
    }
}
