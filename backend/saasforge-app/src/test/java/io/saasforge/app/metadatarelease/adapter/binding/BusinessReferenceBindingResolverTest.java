package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BusinessReferenceBindingResolverTest {
    private final ReleaseAccess access = access();
    private final EnvironmentRequirement requirement = requirement();

    @Test
    void unsupportedNamespacesAndDuplicateProvidersCannotAcceptArbitraryBusinessReferences() {
        var value = new BindingValue.BusinessReference("extension", "target", "a".repeat(64));
        assertThatThrownBy(() -> new BusinessReferenceBindingResolver(List.of()).resolve(BindingScopes.app(access), requirement, value))
                .hasMessage("RELEASE_TARGET_BUSINESS_REFERENCE_UNSUPPORTED");
        var provider = mock(BusinessReferenceBindingProvider.class); when(provider.namespace()).thenReturn("extension");
        assertThatThrownBy(() -> new BusinessReferenceBindingResolver(List.of(provider, provider)))
                .hasMessage("DUPLICATE_BUSINESS_REFERENCE_BINDING_PROVIDER");
    }

    @Test
    void targetProviderMustAuthorizeExactKeyAndCaptureARevisionThatCanBeRechecked() {
        var provider = mock(BusinessReferenceBindingProvider.class); when(provider.namespace()).thenReturn("extension");
        var target = new BusinessReferenceBindingProvider.TargetReference("target", "Target", "a".repeat(64), "revision-1", "b".repeat(64));
        when(provider.resolve(eq(BindingScopes.app(access)), eq(requirement), eq("target"))).thenReturn(java.util.Optional.of(target));
        var resolver = new BusinessReferenceBindingResolver(List.of(provider));
        var value = new BindingValue.BusinessReference("extension", "target", "a".repeat(64));
        var binding = resolver.resolve(BindingScopes.app(access), requirement, value);
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isTrue();
        when(provider.resolve(eq(BindingScopes.app(access)), eq(requirement), eq("target"))).thenReturn(java.util.Optional.of(new BusinessReferenceBindingProvider.TargetReference(
                "target", "Target", "a".repeat(64), "revision-2", "c".repeat(64))));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void providerCannotSubstituteAnotherTargetKeyOrSchema() {
        var provider = mock(BusinessReferenceBindingProvider.class); when(provider.namespace()).thenReturn("extension");
        when(provider.resolve(any(), any(), eq("target"))).thenReturn(java.util.Optional.of(new BusinessReferenceBindingProvider.TargetReference(
                "substitute", "Target", "a".repeat(64), "revision-1", "b".repeat(64))));
        assertThatThrownBy(() -> new BusinessReferenceBindingResolver(List.of(provider)).resolve(BindingScopes.app(access), requirement,
                new BindingValue.BusinessReference("extension", "target", "a".repeat(64))))
                .hasMessage("RELEASE_TARGET_BUSINESS_REFERENCE_MISMATCH");
    }
    private static EnvironmentRequirement requirement() {
        String json = "{\"schemaVersion\":1,\"namespace\":\"extension\",\"schemaDigest\":\"" + "a".repeat(64) + "\"}";
        return new EnvironmentRequirement("business", "BUSINESS_REFERENCE", json, new PortableArtifactJson().digest(json));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of(), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
