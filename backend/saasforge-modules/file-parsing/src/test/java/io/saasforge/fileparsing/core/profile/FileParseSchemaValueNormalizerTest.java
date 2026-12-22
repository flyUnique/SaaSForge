package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator;
import io.saasforge.ai.application.AiOutputValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseSchemaValueNormalizerTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final NetworkntAiOutputValidator validator = new NetworkntAiOutputValidator(mapper);

    @Test
    void inputSchemaOnlyAcceptsExplicitAliasesAndEscapesRegexMetacharacters() throws Exception {
        var schema = mapper.readTree("""
                {"type":"string","enum":["a+b"],"x-file-parse-value-aliases":{"标签(1)":"a+b"}}
                """);
        var accepted = FileParseSchemaValueNormalizer.inputSchema(schema);
        for (String input : java.util.List.of(" a+b ", "A+B", "标签(1)")) {
            validator.validate(mapper.valueToTree(input), accepted.toString());
            assertThat(FileParseSchemaValueNormalizer.normalize(mapper.valueToTree(input), schema).asText()).isEqualTo("a+b");
        }
        for (String input : java.util.List.of("aaab", "标签1", "", "unknown")) {
            assertThatThrownBy(() -> validator.validate(mapper.valueToTree(input), accepted.toString()))
                    .isInstanceOf(AiOutputValidationException.class);
        }
        assertThat(schema.path("enum")).hasSize(1);
    }

    @Test
    void aliasCannotInventAnUndeclaredEnumValue() throws Exception {
        var schema = mapper.readTree("""
                {"type":"string","enum":["valid"],"x-file-parse-value-aliases":{"label":"invalid"}}
                """);
        assertThatThrownBy(() -> FileParseSchemaValueNormalizer.inputSchema(schema)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseSchemaValueNormalizer.normalize(mapper.valueToTree("label"), schema))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unconfiguredFieldsAndExistingConstraintsArePreserved() throws Exception {
        var schema = mapper.readTree("""
                {"type":"object","required":["value"],"additionalProperties":false,"properties":{
                  "value":{"type":"string","enum":["yes","no"],"allOf":[{"not":{"const":"no"}}],
                    "x-file-parse-value-aliases":{"是":"yes","否":"no"}}}}
                """);
        var inputSchema = FileParseSchemaValueNormalizer.inputSchema(schema);
        validator.validate(mapper.readTree("{\"value\":\"是\"}"), inputSchema.toString());
        for (String input : java.util.List.of("{}", "{\"value\":\"no\"}", "{\"value\":\"yes\",\"extra\":1}")) {
            assertThatThrownBy(() -> validator.validate(mapper.readTree(input), inputSchema.toString()))
                    .isInstanceOf(AiOutputValidationException.class);
        }
        var unconfigured = mapper.readTree("{\"type\":\"string\",\"enum\":[\"yes\"]}");
        assertThat(FileParseSchemaValueNormalizer.inputSchema(unconfigured)).isEqualTo(unconfigured);
        assertThat(FileParseSchemaValueNormalizer.normalize(mapper.valueToTree(" YES "), unconfigured).asText()).isEqualTo(" YES ");
    }

    @Test
    void explicitEmptyArrayAliasesAcceptAndNormalizeNullishAiOutput() throws Exception {
        var schema = mapper.readTree("""
                {"type":"object","properties":{
                  "items":{"type":"array","items":{"type":"integer"},"x-file-parse-empty-array-aliases":["无","none","unknown"]}
                }}
                """);
        var inputSchema = FileParseSchemaValueNormalizer.inputSchema(schema);
        for (String input : java.util.List.of("""
                {"items":null}
                """, """
                {"items":" 无 "}
                """, """
                {"items":"NONE"}
                """, """
                {"items":[]}
                """, """
                {"items":[1,2]}
                """)) {
            validator.validate(mapper.readTree(input), inputSchema.toString());
        }
        for (String input : java.util.List.of("""
                {"items":"n/a"}
                """, """
                {"items":[1,"2"]}
                """)) {
            assertThatThrownBy(() -> validator.validate(mapper.readTree(input), inputSchema.toString()))
                    .isInstanceOf(AiOutputValidationException.class);
        }
        assertThat(FileParseSchemaValueNormalizer.normalize(mapper.readTree("""
                {"items":null}
                """), schema).path("items")).isEmpty();
        assertThat(FileParseSchemaValueNormalizer.normalize(mapper.readTree("""
                {"items":" unknown "}
                """), schema).path("items")).isEmpty();
    }

    @Test
    void explicitFallbackMapsUnknownTextAndNullToDeclaredEnumValue() throws Exception {
        var schema = mapper.readTree("""
                {"type":["string","null"],"enum":["income","expense"],
                  "x-file-parse-value-aliases":{"收入":"income","支出":"expense"},
                  "x-file-parse-value-fallback":"expense"}
                """);
        var inputSchema = FileParseSchemaValueNormalizer.inputSchema(schema);

        for (String input : java.util.List.of("null", "\"mixed\"", "\"unknown\"", "\"支出\"")) {
            JsonNode value = mapper.readTree(input);
            validator.validate(value, inputSchema.toString());
            assertThat(FileParseSchemaValueNormalizer.normalize(value, schema).asText()).isEqualTo("expense");
        }
        assertThatThrownBy(() -> validator.validate(mapper.readTree("1"), inputSchema.toString()))
                .isInstanceOf(AiOutputValidationException.class);
    }

    @Test
    void explicitFallbackAlsoCoversAnOmittedRequiredProperty() throws Exception {
        var schema = mapper.readTree("""
                {"type":"object","required":["direction","evidence"],"properties":{
                  "direction":{"type":"string","enum":["income","expense"],
                    "x-file-parse-value-fallback":"expense"},
                  "evidence":{"type":"string"}
                }}
                """);
        var inputSchema = FileParseSchemaValueNormalizer.inputSchema(schema);

        validator.validate(mapper.readTree("{\"evidence\":\"unclassified\"}"), inputSchema.toString());
        assertThat(inputSchema.path("required")).containsExactly(mapper.valueToTree("evidence"));
        assertThat(FileParseSchemaValueNormalizer.normalize(
                mapper.readTree("{\"evidence\":\"unclassified\"}"), schema))
                .isEqualTo(mapper.readTree("{\"direction\":\"expense\",\"evidence\":\"unclassified\"}"));
    }

    @Test
    void fallbackMustTargetADeclaredEnumValue() throws Exception {
        var schema = mapper.readTree("""
                {"type":"string","enum":["valid"],"x-file-parse-value-fallback":"invalid"}
                """);
        assertThatThrownBy(() -> FileParseSchemaValueNormalizer.inputSchema(schema))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileParseSchemaValueNormalizer.normalize(mapper.valueToTree("unknown"), schema))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
