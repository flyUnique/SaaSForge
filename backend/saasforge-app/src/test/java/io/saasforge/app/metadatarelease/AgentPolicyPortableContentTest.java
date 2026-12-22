package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.app.metadatarelease.adapter.AgentPolicyPortableContent;
import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyCodes;
import io.saasforge.agent.core.policy.AgentPolicyScope;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentPolicyPortableContentTest {
    static final AgentPolicyContent CONTENT = new AgentPolicyContent(false, 4, 5, 6, 10007, 80009, 90011, 100013,
            AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE);
    @Test void appAndTenantPoliciesPreserveEveryGovernanceField() {
        for (var target : java.util.List.of(AgentPolicyTarget.forApp(), AgentPolicyTarget.forTenant())) {
            var nativeDefinition = new AgentPolicyInstallationService.Definition(AgentPolicyCodes.RUNTIME, target, CONTENT);
            var portable = AgentPolicyPortableContent.from(nativeDefinition);
            assertThat(portable.toDefinition(Map.of(), null)).isEqualTo(nativeDefinition);
            assertThat(AgentPolicyPortableContent.decode(AgentPolicyPortableContent.encode(portable))).isEqualTo(portable);
        }
    }
    @Test void pinnedTargetsRequireTypedTargetBindingsAndNeverExportSourceNativeIds() {
        var nativeDefinition = new AgentPolicyInstallationService.Definition(AgentPolicyCodes.RUNTIME,
                AgentPolicyTarget.forCapability(9007199254740993L), CONTENT);
        var portable = AgentPolicyPortableContent.from(nativeDefinition);
        assertThat(AgentPolicyPortableContent.encode(portable)).doesNotContain("9007199254740993");
        assertThat(portable.scope()).isEqualTo(AgentPolicyScope.CAPABILITY);
        var bindings = Map.<String, BindingValue>of("agent.policy.target", new BindingValue.CodeReference(BindingValue.Kind.AGENT_CAPABILITY,
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), "target_tool", "4"));
        assertThat(portable.toDefinition(bindings, 9007199254740995L).target().scopeRefId()).isEqualTo(9007199254740995L);
        assertThatThrownBy(() -> portable.toDefinition(Map.of(), null)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void nativeVersionTargetKindsCannotBeInterchangedAndCurrentFieldsAreMandatory() {
        var portable = AgentPolicyPortableContent.from(new AgentPolicyInstallationService.Definition(AgentPolicyCodes.RUNTIME,
                AgentPolicyTarget.forAgentRelease(9007199254740993L), CONTENT));
        var wrong = Map.<String, BindingValue>of("agent.policy.target", new BindingValue.CodeReference(BindingValue.Kind.AGENT_CAPABILITY,
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), "target_tool", "4"));
        assertThatThrownBy(() -> portable.toDefinition(wrong, 9007199254740995L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentPolicyPortableContent.decode("{\"code\":\"runtime\",\"scope\":\"APP\",\"content\":{}}"))
                .isInstanceOf(RuntimeException.class);
    }
}
