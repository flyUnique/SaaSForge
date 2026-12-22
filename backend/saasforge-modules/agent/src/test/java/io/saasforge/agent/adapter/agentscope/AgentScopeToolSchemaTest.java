package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.adapter.agentscope.tool.AgentScopeCapabilityTool;
import io.saasforge.agent.application.runtime.AgentNativeToolService;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentModelVisibleSchema;
import io.saasforge.agent.core.session.AgentScopeInvocation;

import org.junit.jupiter.api.Test;

class AgentScopeToolSchemaTest {
    @Test
    void sdkDefersToTheGovernedCapabilityDeadline() {
        var tool = new AgentScopeCapabilityTool(
                mock(AgentScopeInvocation.class), mock(AgentCapabilityVersion.class), mock(AgentNativeToolService.class));
        assertThat(tool.isTimeoutManaged()).isTrue();
    }

    @Test
    void stripsInternalRoutingAndSecretsAtEverySchemaDepthWithoutChangingBusinessProperties()
            throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var schema =
                json.readTree(
                        """
{"type":"object","x-saasforge-mcp":{"secret":"never"},"properties":{
  "route":{"type":"string"},"items":{"type":"array","items":{"type":"object",
    "x-saasforge-sandbox":{"credential":"never"},"properties":{"secret":{"type":"string"}}}}}}
""");
        var visible = AgentModelVisibleSchema.sanitize(schema);
        assertThat(visible.toString()).doesNotContain("never", "x-saasforge-");
        assertThat(visible.path("properties").has("route")).isTrue();
        assertThat(
                        visible.path("properties")
                                .path("items")
                                .path("items")
                                .path("properties")
                                .has("secret"))
                .isTrue();
        assertThat(schema.toString()).contains("never");
    }
}
