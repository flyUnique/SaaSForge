package io.saasforge.ai.adapter.schema;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.application.AiOutputValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NetworkntAiOutputValidatorTest {

    private final ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
    private final NetworkntAiOutputValidator validator = new NetworkntAiOutputValidator(objectMapper);

    @Test
    void rejectsOutputThatDoesNotMatchTheConfiguredJsonSchema() throws Exception {
        assertThatThrownBy(() -> validator.validate(
                objectMapper.readTree("{\"risk\":4}"),
                "{\"type\":\"object\",\"properties\":{\"risk\":{\"type\":\"string\"}},\"required\":[\"risk\"]}"
        ))
                .isInstanceOf(AiOutputValidationException.class)
                .hasMessageNotContaining("\"risk\":4");
    }
    @Test
    void exposesOnlySchemaLocationsAndKeywordsWithoutOutputValuesOrDynamicKeys() throws Exception {
        var output = objectMapper.readTree("""
                {"direction":"sensitive-value", "secret-property":{"secret-child":42}}
                """);
        String schema = """
                {"type":"object","properties":{"direction":{"enum":["income","expense"]}},
                 "additionalProperties":{"type":"string"}}
                """;
        assertThatThrownBy(() -> validator.validate(output, schema))
                .isInstanceOfSatisfying(AiOutputValidationException.class, failure -> {
                    org.assertj.core.api.Assertions.assertThat(failure.details().toString())
                            .contains("validationIssues", "keyword=enum", "properties/direction/enum", "additionalProperties")
                            .doesNotContain("sensitive-value", "secret-property", "secret-child", "income", "expense");
                });
    }

}
