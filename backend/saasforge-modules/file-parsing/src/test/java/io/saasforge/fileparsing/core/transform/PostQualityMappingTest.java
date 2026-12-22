package io.saasforge.fileparsing.core.transform;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class PostQualityMappingTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final FileParseTransformEngine engine = new FileParseTransformEngine(mapper);

    @Test
    void explicitlyRepairableInvalidScalarRetainsRawEvidenceWithoutUsingDefault() {
        var result = engine.map(json("{\"value\":\"O0\"}"), rules("decimal", true, ",\"default\":7"));

        assertThat(result.value().has("normalized")).isFalse();
        assertThat(result.problems()).hasSize(1);
        assertThat(result.problems().getFirst().code()).isEqualTo("MAPPING_REPAIR_REQUIRED");
        assertThat(result.problems().getFirst().blocking()).isFalse();
        var evidence = mapper.valueToTree(result.problems().getFirst()).path("repair");
        assertThat(evidence.path("sourcePointer").asText()).isEqualTo("/value");
        assertThat(evidence.path("value").asText()).isEqualTo("O0");
        assertThat(evidence.path("ruleId").asText()).isEqualTo("convert-value");
    }

    @Test
    void ordinaryInvalidScalarRemainsBlocking() {
        var result = engine.map(json("{\"value\":\"O0\"}"), rules("decimal", false, ""));
        assertThat(result.problems()).hasSize(1);
        assertThat(result.problems().getFirst().code()).isEqualTo("MAPPING_INVALID_VALUE");
        assertThat(result.problems().getFirst().blocking()).isTrue();
    }

    @Test
    void successfulExplicitlyRepairableConversionProducesRealTypedValue() {
        var result = engine.map(json("{\"value\":\"12.50\"}"), rules("decimal", true, ""));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().path("normalized").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(result.transformations()).hasSize(1);
    }

    @Test
    void repairPolicyCannotDeferInvalidRulesOrMissingRequiredInput() {
        var invalidType = engine.map(json("{\"value\":{}}"), rules("copy", true, ""));
        assertThat(invalidType.problems()).hasSize(1);
        assertThat(invalidType.problems().getFirst().code()).isEqualTo("RULE_INVALID");
        assertThat(invalidType.problems().getFirst().blocking()).isTrue();

        var missing = engine.map(json("{}"), rules("decimal", true, ",\"required\":true"));
        assertThat(missing.problems()).hasSize(1);
        assertThat(missing.problems().getFirst().code()).isEqualTo("MAPPING_REQUIRED");
        assertThat(missing.problems().getFirst().blocking()).isTrue();
    }

    @Test
    void repairPolicyCannotReclassifyResourceBudgetViolation() {
        var source = mapper.createObjectNode().put("value", "1".repeat(65_537));
        var result = engine.map(source, rules("decimal", true, ""));
        assertThat(result.problems()).hasSize(1);
        assertThat(result.problems().getFirst().blocking()).isTrue();
        assertThat(result.problems().getFirst().code()).isNotEqualTo("MAPPING_REPAIR_REQUIRED");
    }

    @Test void numericResourceBudgetsAndInvalidFactorsCannotBecomeRepairSignals() {
        for (String source : java.util.List.of("1e2000000", "1e-2000000", "1e2147483648")) {
            var result = engine.map(json("{\"value\":\"" + source + "\"}"), rules("decimal", true, ""));
            assertThat(result.problems()).singleElement().satisfies(problem -> {
                assertThat(problem.blocking()).isTrue();
                assertThat(problem.repair()).isNull();
            });
        }
        var invalidFactor = engine.map(json("{\"value\":\"0\"}"), rules("decimal", true, ",\"factor\":\"1e2000000\""));
        assertThat(invalidFactor.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("MAPPING_INVALID_VALUE");
            assertThat(problem.repair()).isNull();
            assertThat(problem.blocking()).isTrue();
        });
    }

    private JsonNode rules(String type, boolean repairable, String extra) {
        return json("{\"version\":\"map-current\",\"fields\":[{\"id\":\"convert-value\","
                + "\"source\":\"/value\",\"target\":\"/normalized\",\"type\":\"" + type
                + "\",\"repairOnInvalid\":" + repairable + extra + "}]}");
    }

    private JsonNode json(String text) {
        return mapper.readTree(text);
    }
}
