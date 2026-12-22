package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition;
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

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExecutorBindingResolverTest {
    private final ReleaseAccess access = access();
    private final NativeMetadataOwner owner = new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
    private final String schema = AgentCanonicalJson.sha256Hex(JsonNodeFactory.instance.objectNode());
    private final EnvironmentRequirement requirement = requirement();

    @Test
    void localHandlerMustRegisterItsCodeSchemasAndDeploymentManifest() {
        var provider = mock(LocalTrustedCapabilityBindingProvider.class);
        when(provider.definition()).thenReturn(definition("a".repeat(64)));
        var resolver = new ExecutorBindingResolver(List.of(provider));
        var candidate = resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "")).items().getFirst();
        var binding = resolver.resolve(BindingScopes.app(access), requirement, candidate.value());
        assertThat(binding.value()).isEqualTo(new BindingValue.CodeReference(BindingValue.Kind.CODE_EXECUTOR, owner, "registered-handler", candidate.targetConfigRevision()));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isTrue();
        when(provider.definition()).thenReturn(definition("b".repeat(64)));
        assertThat(resolver.revalidate(BindingScopes.app(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void anEnumNameOrUnregisteredCodeCannotPretendToBeAnExecutor() {
        var resolver = new ExecutorBindingResolver(List.of());
        assertThat(resolver.candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "")).items()).isEmpty();
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.app(access), requirement, new BindingValue.CodeReference(
                BindingValue.Kind.CODE_EXECUTOR, owner, "MANAGED_FUNCTION", "1"))).hasMessage("RELEASE_TARGET_EXECUTOR_UNAVAILABLE");
    }

    @Test
    void duplicateRegisteredReferencesAndMismatchedSchemasFailClosed() {
        var provider = mock(LocalTrustedCapabilityBindingProvider.class); when(provider.definition()).thenReturn(definition("a".repeat(64)));
        assertThatThrownBy(() -> new ExecutorBindingResolver(List.of(provider, provider)))
                .hasMessage("DUPLICATE_LOCAL_EXECUTOR_REFERENCE");
        var input = JsonNodeFactory.instance.objectNode().put("type", "string");
        when(provider.definition()).thenReturn(new LocalTrustedCapabilityDefinition("registered-handler", input,
                JsonNodeFactory.instance.objectNode(), "a".repeat(64)));
        assertThat(new ExecutorBindingResolver(List.of(provider)).candidates(BindingScopes.app(access), requirement, new CandidateQuery(0, 20, "")).items()).isEmpty();
    }

    private static LocalTrustedCapabilityDefinition definition(String implementation) {
        return new LocalTrustedCapabilityDefinition("registered-handler", JsonNodeFactory.instance.objectNode(),
                JsonNodeFactory.instance.objectNode(), implementation);
    }
    private EnvironmentRequirement requirement() {
        var json = new PortableArtifactJson();
        String contract = json.canonicalJson(Map.of("schemaVersion", 1, "capabilityCode", "registered-handler",
                "inputSchemaDigest", schema, "outputSchemaDigest", schema));
        return new EnvironmentRequirement("executor", "CODE_EXECUTOR", contract, json.digest(contract));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("agent:capability:read"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
