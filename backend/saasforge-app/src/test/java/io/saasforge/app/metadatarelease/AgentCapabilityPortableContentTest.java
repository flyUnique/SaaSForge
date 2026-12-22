package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.capability.AgentCapabilityInstallationService;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.app.metadatarelease.adapter.AgentCapabilityPortableContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentCapabilityPortableContentTest {
    @Test void completeNativeGovernanceRoundTripsWithExplicitTargetPermissionBinding() {
        var source = AgentCapabilityOwnedApplicationPostgresTest.definition();
        var portable = AgentCapabilityPortableContent.from(source, null);
        var encoded = AgentCapabilityPortableContent.encode(portable);
        assertThat(encoded).doesNotContain("agent:capability:read").contains("0.123456789123456789");
        assertThat(AgentCapabilityPortableContent.decode(encoded)).isEqualTo(portable);
        assertThat(portable.bindingSlots()).containsExactly(Map.entry("agent.capability.permission.0", BindingValue.Kind.PERMISSION));
        var target = portable.toDefinition(Map.of("agent.capability.permission.0", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "agent:capability:read")), null);
        assertThat(target).isEqualTo(source);
        assertThatThrownBy(() -> portable.toDefinition(Map.of(), null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void compensationIsAnExactPortableDependencyRatherThanASourceNativeId() {
        var source = AgentCapabilityOwnedApplicationPostgresTest.definition(); var s = source.specification();
        var spec = new AgentCapabilitySpecification(s.executionTarget(), s.inputSchema(), s.outputSchema(), s.dataClassification(), s.requiredPermissions(),
                s.allowedPrincipalTypes(), s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(),
                s.retryPolicyPayload(), s.costModelPayload(), s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), 9007199254740993L);
        var compensation = new ArtifactRef(new ArtifactKey("AGENT_CAPABILITY", "APP", "source", null, "compensate"), "source-domain", "3", "a".repeat(64));
        var portable = AgentCapabilityPortableContent.from(new AgentCapabilityInstallationService.Definition(source.code(), source.name(), source.kind(), spec), compensation);
        assertThat(portable.dependencies()).containsExactly(compensation);
        assertThat(AgentCapabilityPortableContent.encode(portable)).doesNotContain("9007199254740993");
        var binding = Map.<String, BindingValue>of("agent.capability.permission.0", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION,
                new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "target:read"));
        assertThat(portable.toDefinition(binding, 9007199254740995L).specification().compensationCapabilityVersionId()).isEqualTo(9007199254740995L);
        assertThatThrownBy(() -> AgentCapabilityPortableContent.from(source, compensation)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> portable.toDefinition(binding, null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void allNativeExecutionFamiliesRemainExplicitAndOmittedCurrentFieldsAreRejected() {
        var source = AgentCapabilityOwnedApplicationPostgresTest.definition(); var s = source.specification();
        for (var family : AgentCapabilityExecutionTarget.values()) {
            var spec = new AgentCapabilitySpecification(family, s.inputSchema(), s.outputSchema(), s.dataClassification(), s.requiredPermissions(),
                    s.allowedPrincipalTypes(), s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(),
                    s.retryPolicyPayload(), s.costModelPayload(), s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), null);
            var portable = AgentCapabilityPortableContent.from(new AgentCapabilityInstallationService.Definition(source.code(), source.name(), source.kind(), spec), null);
            assertThat(AgentCapabilityPortableContent.decode(AgentCapabilityPortableContent.encode(portable)).specification().executionTarget()).isEqualTo(family);
        }
        assertThatThrownBy(() -> AgentCapabilityPortableContent.decode("{\"code\":\"tool\",\"name\":\"tool\",\"kind\":\"TOOL\"}"))
                .isInstanceOf(RuntimeException.class);
    }
    @Test void nativeDeploymentExtensionsCannotLeakThroughTheGenericGovernanceProjection() {
        var source = AgentCapabilityOwnedApplicationPostgresTest.definition(); var s = source.specification();
        var input = (tools.jackson.databind.node.ObjectNode) s.inputSchema();
        input.putObject("x-saasforge-mcp").put("connectionId", "9007199254740993").put("snapshotId", "9007199254740995");
        var spec = new AgentCapabilitySpecification(AgentCapabilityExecutionTarget.MCP, input, s.outputSchema(), s.dataClassification(), s.requiredPermissions(),
                s.allowedPrincipalTypes(), s.allowedAuthenticationMethods(), s.audiences(), s.riskLevel(), s.minimumApprovalMode(), s.idempotencyMode(),
                s.retryPolicyPayload(), s.costModelPayload(), s.timeoutMillis(), s.maxInputBytes(), s.maxOutputBytes(), null);
        assertThatThrownBy(() -> AgentCapabilityPortableContent.from(new AgentCapabilityInstallationService.Definition(source.code(), source.name(), source.kind(), spec), null))
                .hasMessage("AGENT_CAPABILITY_DEPLOYMENT_PROJECTION_REQUIRED");
    }

}
