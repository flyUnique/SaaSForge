package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.sandbox.core.runtime.SandboxOperationType;
import io.saasforge.sandbox.provider.SandboxProvider;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderConformanceDeclaration;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class NativeDeploymentBindingTest {
    private final ReleaseAccess access = access(Set.of("sandbox:config:read"));
    private final NativeMetadataOwner global = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);



    @Test
    void sandboxBindingRequiresTheActualRegisteredProtocolAndOperationDeclaration() {
        var provider = mock(SandboxProvider.class);
        when(provider.providerCode()).thenReturn("worker"); when(provider.protocolVersion()).thenReturn("v2");
        when(provider.conformanceDeclaration()).thenReturn(SandboxProviderConformanceDeclaration.sandboxFunctionRuntime());
        when(provider.allowedRouteScopes()).thenReturn(Set.of(MetadataScope.APP));
        when(provider.routeFields()).thenReturn(List.of());
        var registered = mock(SandboxProviderBinding.class);
        when(registered.providerCode()).thenReturn("worker"); when(registered.protocolVersion()).thenReturn("v2");
        when(registered.provider()).thenReturn(provider);
        var registry = mock(SandboxProviderRegistry.class);
        when(registry.listRegistered()).thenReturn(List.of(registered)); when(registry.require("worker", "v2")).thenReturn(registered);
        var resolver = new SandboxProviderBindingResolver(registry);
        var requirement = requirement("SANDBOX_PROVIDER", "{\"schemaVersion\":1,\"protocolVersion\":\"v2\",\"routeScope\":\"APP\",\"requiredOperations\":[\"FILE_READ\"]}");
        var candidate = resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "")).items().getFirst();
        var binding = resolver.resolve(BindingScopes.app(access), requirement, candidate.value());
        assertThat(binding.value()).isEqualTo(new BindingValue.CodeReference(BindingValue.Kind.SANDBOX_PROVIDER, global, "worker", "v2"));
        when(provider.conformanceDeclaration()).thenReturn(new SandboxProviderConformanceDeclaration(true, Set.of(SandboxOperationType.SANDBOX_CREATE)));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void sandboxGlobalScopeAndUnsupportedProtocolDoNotOfferAUsableCandidate() {
        var registry = mock(SandboxProviderRegistry.class);
        var resolver = new SandboxProviderBindingResolver(registry);
        assertThatThrownBy(() -> resolver.candidates(BindingScopes.app(access), requirement("SANDBOX_PROVIDER",
                "{\"schemaVersion\":1,\"protocolVersion\":\"v2\",\"routeScope\":\"GLOBAL\",\"requiredOperations\":[]}"), new CandidateQuery(0, 20, "")))
                .hasMessage("RELEASE_TARGET_SANDBOX_GLOBAL_DENIED");
    }


    private static EnvironmentRequirement requirement(String kind, String contract) {
        return new EnvironmentRequirement("target", kind, contract, new PortableArtifactJson().digest(contract));
    }
    private static ReleaseAccess access(Set<String> permissions) {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
