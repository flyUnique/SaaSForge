package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.core.app.IamApp;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.port.IamAppRepository;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TenantBindingResolverTest {
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final IamAppRepository apps = mock(IamAppRepository.class);
    private final TenantBindingResolver resolver = new TenantBindingResolver(authentication, apps);
    private final ReleaseAccess access = access();
    private final EnvironmentRequirement requirement = new EnvironmentRequirement("tenant:source", "TENANT", "{}",
            new PortableArtifactJson().digest("{}"));

    @BeforeEach
    void prepare() {
        when(authentication.availableTenants(31L, 21L)).thenReturn(List.of(
                new TenantContext(17L, "target", "INTERNAL", "Target tenant", 1L)));
        when(apps.findByIds(List.of(21L))).thenReturn(List.of(new IamApp(21L, "saasforge", "SaaSForge", "ACTIVE")));
        when(apps.findGrantsByTenantId(17L)).thenReturn(List.of(grant("ACTIVE", 1)));
        when(authentication.createSecurityContext(31L,17L,access.securityContext().appContext())).thenReturn(targetContext(Set.of("metadata-release:binding:write")));
    }

    @Test
    void membershipWithoutCurrentTargetBindingPermissionDoesNotAuthorizeSelection() {
        when(authentication.createSecurityContext(31L,17L,access.securityContext().appContext())).thenReturn(targetContext(Set.of()));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access),requirement,new BindingValue.Tenant(17L)))
                .hasMessage("RELEASE_TARGET_TENANT_DENIED");
        assertThat(resolver.candidates(BindingScopes.app(access),requirement,new CandidateQuery(0,20,"")).items()).isEmpty();
    }

    @Test
    void mapsDifferentTargetTenantWithoutReplacingTrustedCaller() {
        var resolved = resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.Tenant(17L));
        assertThat(resolved.value()).isEqualTo(new BindingValue.Tenant(17L));
        assertThat(access.operationTenantId()).isEqualTo(11L);
        assertThat(access.securityContext().tenantId()).isEqualTo(11L);
        assertThat(resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "Target")).items()).hasSize(1);
    }

    @Test
    void refusesNonMemberInactiveAppAndMissingTargetAppGrant() {
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.Tenant(18L)))
                .hasMessage("RELEASE_TARGET_TENANT_DENIED");
        when(apps.findByIds(List.of(21L))).thenReturn(List.of(new IamApp(21L, "saasforge", "SaaSForge", "DISABLED")));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.Tenant(17L)))
                .hasMessage("RELEASE_TARGET_APP_DISABLED");
        when(apps.findByIds(List.of(21L))).thenReturn(List.of(new IamApp(21L, "saasforge", "SaaSForge", "ACTIVE")));
        when(apps.findGrantsByTenantId(17L)).thenReturn(List.of(
                new IamTenantAppGrant(71L, 17L, 22L, "ACTIVE", Instant.EPOCH, null, Instant.EPOCH, Instant.EPOCH, 1)));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.Tenant(17L)))
                .hasMessage("RELEASE_TARGET_TENANT_APP_DISABLED");
    }

    @Test
    void grantRevisionChangeInvalidatesCapturedEvidence() {
        var resolved = resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.Tenant(17L));
        when(apps.findGrantsByTenantId(17L)).thenReturn(List.of(grant("ACTIVE", 2)));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, resolved).valid()).isFalse();
        when(apps.findGrantsByTenantId(17L)).thenReturn(List.of(grant("DISABLED", 3)));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, resolved).valid()).isFalse();
    }

    private SecurityContext targetContext(Set<String> permissions) {
        var original = access.securityContext();
        return new SecurityContext(new TenantContext(17L,"target","INTERNAL","Target",1),original.appContext(),original.actor(),
                original.roleCodes(),permissions,original.dataScopes(),original.traceId());
    }

    private IamTenantAppGrant grant(String status, long version) {
        return new IamTenantAppGrant(71L, 17L, 21L, status, Instant.EPOCH, null, Instant.EPOCH,
                Instant.EPOCH.plusSeconds(version), version);
    }

    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("metadata-release:binding:write"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
