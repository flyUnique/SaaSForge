package io.saasforge.agent.adapter.agentscope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import java.util.List;

class AgentScopeStructuredOutputTest {
    @Test
    void providerObjectEnvelopePreservesScalarSchemaAndRebasesLocalReferences() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var original =
                json.readTree(
                        "{\"$defs\":{\"value\":{\"type\":\"string\"}},\"$ref\":\"#/$defs/value\"}");
        var encoded = AgentScopeStructuredOutput.schema(original);
        assertThat(encoded.path("type").asText()).isEqualTo("object");
        assertThat(encoded.path("properties").path("output").path("$ref").asText())
                .isEqualTo("#/properties/output/$defs/value");
        assertThat(original.path("$ref").asText()).isEqualTo("#/$defs/value");
        var resource = json.readTree("{\"$id\":\"urn:example:resource\",\"$ref\":\"#\"}");
        assertThat(AgentScopeStructuredOutput.schema(resource).path("properties").path("output"))
                .isEqualTo(resource);
    }

    @Test
    void localReferenceRebasingDoesNotRewriteLiteralJsonValues() throws Exception {
        var json = new tools.jackson.databind.json.JsonMapper();
        var original =
                json.readTree(
                        """
{"type":"object","properties":{"value":{"$ref":"#/$defs/node"}},
"$defs":{"node":{"type":"string"}},"default":{"$ref":"#"},"const":{"$ref":"#/literal"}}
""");
        var content = AgentScopeStructuredOutput.schema(original).path("properties").path("output");
        assertThat(content.path("default")).isEqualTo(original.path("default"));
        assertThat(content.path("const")).isEqualTo(original.path("const"));
        assertThat(content.path("properties").path("value").path("$ref").asText())
                .isEqualTo("#/properties/output/$defs/node");
    }

    @Test
    void acceptsOnlyOneExactEnvelopeAndDisplaysOnlyTheCanonicalValue() {
        assertThat(AgentScopeStructuredOutput.display("{\"output\":\"hello\"}")).isEqualTo("hello");
        assertThat(
                        AgentScopeStructuredOutput.decode("{\"output\":{\"text\":\"hello\"}}")
                                .path("text")
                                .asText())
                .isEqualTo("hello");
        for (var invalid :
                List.of(
                        "\"hello\"",
                        "{}",
                        "[]",
                        "{\"output\":\"ok\",\"extra\":true}",
                        "{\"output\":1,\"output\":2}",
                        "{\"output\":1} {}")) {
            assertThatThrownBy(() -> AgentScopeStructuredOutput.decode(invalid))
                    .hasMessage("AGENT_FINAL_SCHEMA_INVALID");
        }
    }
}
