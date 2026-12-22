package io.saasforge.agent.application.runtime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.runtime.AgentFinalResponsePolicy;
import io.saasforge.agent.port.runtime.AgentFinalResponseReferencePolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentFinalResponseValidatorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String POLICY_DIGEST = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private final AgentFinalResponseValidator validator = new AgentFinalResponseValidator();

    @Test
    void validCanonicalJsonReturnsDigestBytesAndPinnedClassification() throws Exception {
        JsonNode first = OBJECT_MAPPER.readTree("{\"answer\":\"accepted\",\"risk\":1}");
        JsonNode reordered = OBJECT_MAPPER.readTree("{\"risk\":1,\"answer\":\"accepted\"}");

        AgentFinalResponseValidation validation = validator.validate(policy(256), first);
        AgentFinalResponseValidation second = validator.validate(policy(256), reordered);

        assertThat(validation.output()).isEqualTo(first);
        assertThat(validation.output()).isNotSameAs(first);
        assertThat(validation.outputDigest()).matches("[0-9a-f]{64}");
        assertThat(validation.outputDigest()).isEqualTo(second.outputDigest());
        assertThat(validation.utf8Bytes()).isEqualTo(30L);
        assertThat(validation.dataClassification()).isEqualTo(AgentDataClassification.INTERNAL);
        assertThat(validation.toString()).doesNotContain("accepted");
    }

    @Test
    void rejectsSchemaFailureWithStableCodeAndNoOutputSnippet() throws Exception {
        JsonNode invalid = OBJECT_MAPPER.readTree("{\"answer\":\"plain sensitive text\",\"risk\":\"high\"}");

        assertThatThrownBy(() -> validator.validate(policy(256), invalid))
                .isInstanceOf(AgentFinalResponseValidationException.class)
                .extracting("safeCode")
                .isEqualTo("AGENT_FINAL_SCHEMA_INVALID");
        assertThatThrownBy(() -> validator.validate(policy(256), invalid))
                .hasMessageNotContaining("plain sensitive text")
                .hasMessageNotContaining("\"risk\":\"high\"");
    }

    @Test
    void rejectsOutputPastUtf8ByteLimitWithStableCode() throws Exception {
        JsonNode tooLarge = OBJECT_MAPPER.readTree("{\"answer\":\"0123456789\",\"risk\":1}");

        assertThatThrownBy(() -> validator.validate(policy(12), tooLarge))
                .isInstanceOf(AgentFinalResponseValidationException.class)
                .extracting("safeCode")
                .isEqualTo("AGENT_FINAL_OUTPUT_TOO_LARGE");
    }

    @Test
    void inlineOnlyRejectsReservedReferenceFieldsAnywhereInTree() throws Exception {
        JsonNode withNestedReference = OBJECT_MAPPER.readTree("""
                {
                  "answer": "accepted",
                  "risk": 1,
                  "details": {
                    "artifactRef": "file-1"
                  }
                }
                """);

        assertThatThrownBy(() -> validator.validate(policy(512), withNestedReference))
                .isInstanceOf(AgentFinalResponseValidationException.class)
                .extracting("safeCode")
                .isEqualTo("AGENT_FINAL_REFERENCE_FORBIDDEN");
    }

    private static AgentFinalResponsePolicy policy(long maxOutputBytes) {
        return new AgentFinalResponsePolicy(
                """
                        {
                          "type": "object",
                          "additionalProperties": false,
                          "properties": {
                            "answer": { "type": "string" },
                            "risk": { "type": "integer" },
                            "details": { "type": "object" }
                          },
                          "required": ["answer", "risk"]
                        }
                        """,
                maxOutputBytes,
                AgentDataClassification.INTERNAL,
                AgentFinalResponseReferencePolicy.INLINE_ONLY,
                POLICY_DIGEST
        );
    }
}
