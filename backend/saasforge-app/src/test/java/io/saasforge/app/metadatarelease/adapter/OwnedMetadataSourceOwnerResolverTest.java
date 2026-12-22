package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OwnedMetadataSourceOwnerResolverTest {
    private final IamAuthenticationService authentication = mock(IamAuthenticationService.class);
    private final TenantContext entry = new TenantContext(2L, "entry", "ORGANIZATION", "Entry", 1L);
    private final SecurityContext original = new SecurityContext(entry, new AppContext(3L, "saasforge", "SaaSForge", 1L),
            new SecurityActor(PrincipalType.SYS_USER, 7L, "Reader", "INTERNAL"), Set.of(), Set.of(), List.of(), "source-owner");
    private final ReleaseAccess access = new ReleaseAccess(3L, "saasforge", 2L, new ReleaseActor(PrincipalType.SYS_USER, 7L, null), original);
    @Test void resolvesPhysicalIndependentTenantByCurrentAuthorizedAppMembershipWithoutReplacingCaller() {
        var tenant = new TenantContext(5L, "source", "ORGANIZATION", "Source", 1L);
        when(authentication.availableTenants(7L, 3L)).thenReturn(List.of(tenant));
        var resolver = new OwnedMetadataSourceOwnerResolver(authentication);
        assertThat(resolver.resolve(access, new ArtifactKey("MESSAGE_TEMPLATE", "TENANT", "saasforge", "source", "notice")))
                .isEqualTo(new NativeMetadataOwner(MetadataScope.TENANT, 3L, 5L));
        verify(authentication).availableTenants(7L, 3L);
        assertThat(access.securityContext()).isSameAs(original);
        when(authentication.availableTenants(7L, 3L)).thenReturn(List.of());
        assertThatThrownBy(() -> resolver.resolve(access, new ArtifactKey("MESSAGE_TEMPLATE", "TENANT", "saasforge", "source", "notice")))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void explicitAppGlobalAndWrongAppAreDistinctContracts() {
        var resolver = new OwnedMetadataSourceOwnerResolver(authentication);
        assertThat(resolver.resolve(access, new ArtifactKey("MESSAGE_TEMPLATE", "APP", "saasforge", null, "notice")))
                .isEqualTo(new NativeMetadataOwner(MetadataScope.APP, 3L, null));
        assertThat(resolver.resolve(access, new ArtifactKey("CACHE_POLICY", "GLOBAL", null, null, "scene")))
                .isEqualTo(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
        assertThatThrownBy(() -> resolver.resolve(access, new ArtifactKey("MESSAGE_TEMPLATE", "APP", "foreign", null, "notice")))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(authentication);
    }
}
