package io.saasforge.agent.core.skill;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class AgentSkillRuntimePolicyTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();

    @Test
    void admitsDeclaredResourcePromptAndTrustedApplicability() throws Exception {
        var content = new AgentSkillContent("Use declared context",
                json.readTree("""
                        [{"type":"MCP_RESOURCE","connectionCode":"registry","uri":"data://rules","required":true},
                         {"type":"MCP_PROMPT","connectionCode":"registry","name":"review","arguments":{"language":"zh"},"required":false}]
                        """),
                json.readTree("""
                        {"principalTypes":["SYS_USER"],"authenticationMethods":["BEARER"],
                         "tenantTypes":["ADMIN"],"requiredPermissions":["agent:mcp:execute"]}
                        """));
        assertThatCode(() -> AgentSkillRuntimePolicy.requireSupported(content)).doesNotThrowAnyException();
    }

    @Test
    void admitsResourceTemplateWithExplicitStringVariables() throws Exception {
        var content = new AgentSkillContent("Template context", json.readTree("""
                [{"type":"MCP_RESOURCE_TEMPLATE","connectionCode":"registry",
                  "uriTemplate":"data://records/{record}{?locale}",
                  "arguments":{"record":"A/B","locale":"zh"},"required":true}]
                """), json.createObjectNode());
        assertThatCode(() -> AgentSkillRuntimePolicy.requireSupported(content)).doesNotThrowAnyException();
    }

    @Test
    void rejectsUnknownConditionsInsteadOfIgnoringThem() throws Exception {
        var content = new AgentSkillContent("Instructions", json.createArrayNode(),
                json.readTree("{\"arbitraryExpression\":\"true\"}"));
        assertThatThrownBy(() -> AgentSkillRuntimePolicy.requireSupported(content))
                .hasMessage("AGENT_SKILL_APPLICABILITY_INVALID");
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "[{\"type\":\"HTTP\",\"connectionCode\":\"registry\",\"uri\":\"https://example.com\"}]",
        "[{\"type\":\"MCP_RESOURCE\",\"connectionCode\":\"registry\",\"uri\":\"relative\"}]",
        "[{\"type\":\"MCP_RESOURCE\",\"connectionCode\":\"registry\",\"uri\":\"data://rules\",\"required\":\"false\"}]",
        "[{\"type\":\"MCP_PROMPT\",\"connectionCode\":\"registry\",\"name\":\"review\",\"arguments\":{\"count\":10}}]",
        "[{\"type\":\"MCP_PROMPT\",\"connectionCode\":\"registry\",\"name\":\"review\",\"system\":true}]"
    })
    void rejectsUnboundedOrUndeclaredReferenceShapes(String refs) throws Exception {
        var content = new AgentSkillContent("Instructions", json.readTree(refs), json.createObjectNode());
        assertThatThrownBy(() -> AgentSkillRuntimePolicy.requireSupported(content))
                .hasMessage("AGENT_SKILL_RESOURCE_INVALID");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
        "{\"requiredPermissions\":[]}", "{\"principalTypes\":[\"CHANNEL\"]}",
        "{\"authenticationMethods\":[\"UNKNOWN\"]}",
        "{\"tenantTypes\":[\"ADMIN\",\"ADMIN\"]}", "{\"requiredPermissions\":[true]}"
    })
    void rejectsInvalidApplicability(String rules) throws Exception {
        assertThatThrownBy(() -> AgentSkillApplicability.validate(json.readTree(rules)))
                .hasMessage("AGENT_SKILL_APPLICABILITY_INVALID");
    }

    @Test
    void applicabilityRequiresAllPredicatesAndAllPermissions() throws Exception {
        var current = org.mockito.Mockito.mock(io.saasforge.security.SecurityContext.class,
                org.mockito.Answers.RETURNS_DEEP_STUBS);
        org.mockito.Mockito.when(current.actor().actorType())
                .thenReturn(io.saasforge.security.PrincipalType.SYS_USER);
        org.mockito.Mockito.when(current.authMethod()).thenReturn(io.saasforge.security.AuthenticationMethod.BEARER);
        org.mockito.Mockito.when(current.tenantContext().tenantType()).thenReturn("ADMIN");
        org.mockito.Mockito.when(current.hasPermission("one")).thenReturn(true);
        var rules = json.readTree("""
                {"principalTypes":["SYS_USER","CUSTOMER"],"authenticationMethods":["BEARER"],
                 "tenantTypes":["ADMIN"],"requiredPermissions":["one","two"]}
                """);
        assertThat(AgentSkillApplicability.matches(rules, current)).isFalse();
        org.mockito.Mockito.when(current.hasPermission("two")).thenReturn(true);
        assertThat(AgentSkillApplicability.matches(rules, current)).isTrue();
        org.mockito.Mockito.when(current.authMethod()).thenReturn(io.saasforge.security.AuthenticationMethod.API_KEY);
        assertThat(AgentSkillApplicability.matches(rules, current)).isFalse();
    }

}
