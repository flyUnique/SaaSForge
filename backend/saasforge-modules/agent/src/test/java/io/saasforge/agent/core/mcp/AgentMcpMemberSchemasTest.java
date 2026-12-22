package io.saasforge.agent.core.mcp;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpMemberSchemasTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private String digest(String uri) {
        return AgentMcpMemberSchemas.schemaDigest(json.createObjectNode().put("uriTemplate", uri).put("mimeType", "text/plain"), AgentMcpMemberSchemas.MemberType.RESOURCE_TEMPLATE);
    }
    @Test void promptAdmissionAndRuntimeShareRequiredArgumentAndDescriptorLimits() {
        var prompt = json.createObjectNode().put("name", "explain");
        prompt.putArray("arguments").addObject().put("name", "subject").put("required", true);
        AgentMcpMemberSchemas.validateArguments(prompt, AgentMcpMemberSchemas.MemberType.PROMPT, java.util.Map.of("subject", "test"));
        assertThatThrownBy(() -> AgentMcpMemberSchemas.validateArguments(prompt, AgentMcpMemberSchemas.MemberType.PROMPT, java.util.Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AgentMcpMemberSchemas.validateArguments(prompt, AgentMcpMemberSchemas.MemberType.PROMPT, java.util.Map.of("subject", "test", "extra", "test"))).isInstanceOf(IllegalArgumentException.class);
        var excessive = json.createObjectNode().put("name", "too-many"); var args = excessive.putArray("arguments");
        for (int index = 0; index < 33; index++) args.addObject().put("name", "p" + index);
        assertThatThrownBy(() -> AgentMcpMemberSchemas.schemaDigest(excessive, AgentMcpMemberSchemas.MemberType.PROMPT)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void templateBindingCompatibilityUsesExpansionContractInsteadOfSourceEnvironmentLocations() {
        assertThat(digest("source://catalog/{topic}{?locale}" )).isEqualTo(digest("target://library/{topic}{?locale}"));
        assertThat(digest("source://catalog/{topic}{?locale}" )).isNotEqualTo(digest("target://library/{entry}{?locale}"));
        assertThat(digest("source://catalog/{topic}" )).isNotEqualTo(digest("target://library/{+topic}"));
        assertThat(digest("source://catalog/{topic:3}" )).isNotEqualTo(digest("target://library/{topic:4}"));
    }
}
