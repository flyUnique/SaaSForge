package io.saasforge.agent.application.capability;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.core.capability.AgentCapabilityDeclaration;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityHandler;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalCapabilityDeploymentTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final AgentCapabilityDeclaration definition = new AgentCapabilityDeclaration("local_tool", "Local tool", AgentCapabilityKind.TOOL,
            AgentCapabilityInstallationServiceTest.specification(AgentCapabilityExecutionTarget.LOCAL_TRUSTED));
    @Test void declaredProviderSharesExactSchemaAdmissionAndFullDeploymentRevision() {
        var provider = mock(io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        var registered = new io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition(definition.code(),
                definition.specification().inputSchema(), definition.specification().outputSchema(), "d".repeat(64));
        when(provider.definition()).thenReturn(registered);
        assertThat(provider.supportsDefinition(definition)).isTrue();
        assertThat(provider.deploymentRevision(definition)).isEqualTo("d".repeat(64));
        var foreign = new AgentCapabilityDeclaration("other_tool", definition.name(), definition.kind(), definition.specification());
        assertThat(provider.supportsDefinition(foreign)).isFalse();
        assertThatThrownBy(() -> provider.deploymentRevision(foreign)).isInstanceOf(IllegalArgumentException.class);
        when(provider.definition()).thenReturn(new io.saasforge.agent.port.runtime.LocalTrustedCapabilityDefinition(registered.capabilityCode(),
                new tools.jackson.databind.json.JsonMapper().createObjectNode().put("type", "string"), registered.outputSchema(), "e".repeat(64)));
        assertThat(provider.supportsDefinition(definition)).isFalse();
    }
    @Test void pureDeclarationRequiresOneRegisteredHandlerAndStableManifest() {
        var handler = mock(LocalTrustedCapabilityHandler.class);
        when(handler.supportsDefinition(any())).thenReturn(true);
        when(handler.deploymentRevision(any())).thenReturn("a".repeat(64));
        var deployment = new LocalCapabilityDeployment(List.of(handler));
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 21L, 12L);
        var first = deployment.inspect(null, owner, definition, TEST_EXECUTION_FENCE);
        assertThat(deployment.lock(null, owner, definition)).isEqualTo(first);
        when(handler.deploymentRevision(any())).thenReturn("b".repeat(64));
        assertThat(deployment.lock(null, owner, definition)).isNotEqualTo(first);
        assertThatThrownBy(() -> new LocalCapabilityDeployment(List.of()).inspect(null, owner, definition, TEST_EXECUTION_FENCE)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new LocalCapabilityDeployment(List.of(handler, handler)).inspect(null, owner, definition, TEST_EXECUTION_FENCE)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void deploymentRegistryRejectsMissingAndDuplicateTargets() {
        var local = new LocalCapabilityDeployment(List.of());
        var binding = new io.saasforge.agent.port.metadata.AgentCapabilityDeploymentTarget(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, local);
        assertThatThrownBy(() -> new CompositeCapabilityDeployment(List.of(binding, binding))).isInstanceOf(IllegalArgumentException.class);
        var registry = new CompositeCapabilityDeployment(List.of(binding));
        var remote = new AgentCapabilityDeclaration("remote_tool", "Remote tool", AgentCapabilityKind.TOOL,
                AgentCapabilityInstallationServiceTest.specification(AgentCapabilityExecutionTarget.MCP));
        assertThatThrownBy(() -> registry.inspect(null, new NativeMetadataOwner(MetadataScope.APP, 21L, null), remote, TEST_EXECUTION_FENCE))
                .isInstanceOf(IllegalStateException.class).hasMessage("AGENT_CAPABILITY_EXECUTOR_UNAVAILABLE");
    }
    @Test void localManifestCannotAdmitOtherExecutionTargets() {
        var deployment = new LocalCapabilityDeployment(List.of());
        var remote = new AgentCapabilityDeclaration("remote_tool", "Remote tool", AgentCapabilityKind.TOOL,
                AgentCapabilityInstallationServiceTest.specification(AgentCapabilityExecutionTarget.MCP));
        assertThatThrownBy(() -> deployment.inspect(null, new NativeMetadataOwner(MetadataScope.APP, 21L, null), remote, TEST_EXECUTION_FENCE)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void nativeSchemaAllowsBooleanButRejectsExternalReferencesAndWrongShapes() {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        assertThat(io.saasforge.agent.core.capability.AgentCapabilityDefinitions.schema(mapper.getNodeFactory().booleanNode(false))).isEqualTo(mapper.getNodeFactory().booleanNode(false));
        assertThatThrownBy(() -> io.saasforge.agent.core.capability.AgentCapabilityDefinitions.schema(mapper.createObjectNode().put("$ref", "https://example.invalid/schema")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> io.saasforge.agent.core.capability.AgentCapabilityDefinitions.schema(mapper.createArrayNode())).isInstanceOf(IllegalArgumentException.class);
    }
}
