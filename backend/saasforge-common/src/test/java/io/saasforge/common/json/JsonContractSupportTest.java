package io.saasforge.common.json;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonContractSupportTest {
    @org.junit.jupiter.api.Test
    void rejectsExponentExpansionBeforeAllocatingBeyondTheJsonValueBudget() throws Exception {
        var mapper = JsonContractSupport.strictMapper();
        for (String value : java.util.List.of("1e2000000", "1e-2000000")) {
            var parsed = mapper.readTree(value);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> JsonContractSupport.canonicalJson(parsed))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("number exceeds");
        }
        org.assertj.core.api.Assertions.assertThat(JsonContractSupport.canonicalJson(mapper.readTree("1e10000")))
                .hasSize(10001);
    }

    record Contract(String code, int count, Mode mode) { }
    enum Mode { ACTIVE }

    @Test
    void canonicalTreeNormalizesEquivalentIntegralAndDecimalNodeTypesWithoutPrecisionLoss() {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var first = mapper.createObjectNode().put("count", 1).put("value", new java.math.BigDecimal("0.123456789123456789"));
        var second = mapper.createObjectNode().put("count", 1L).put("value", new java.math.BigDecimal("0.1234567891234567890"));
        assertThat(JsonContractSupport.canonicalTree(first)).isEqualTo(JsonContractSupport.canonicalTree(second));
        assertThat(JsonContractSupport.canonicalTree(first).get("value").decimalValue()).isEqualByComparingTo("0.123456789123456789");
    }

    @Test
    void rejectsCoercedTextNumbersEnumsDuplicatesTrailingTokensAndUnknownProperties() {
        var mapper = JsonContractSupport.strictMapper();
        for (var source : java.util.List.of("{\"code\":12,\"count\":1,\"mode\":\"ACTIVE\"}",
                "{\"code\":\"a\",\"count\":1.2,\"mode\":\"ACTIVE\"}", "{\"code\":\"a\",\"count\":1,\"mode\":0}",
                "{\"code\":\"a\",\"code\":\"b\",\"count\":1,\"mode\":\"ACTIVE\"}", "{} {}",
                "{\"code\":\"a\",\"count\":1,\"mode\":\"ACTIVE\",\"ignored\":true}")) {
            assertThatThrownBy(() -> mapper.readValue(source, Contract.class)).as("Invalid contract: %s", source)
                    .isInstanceOf(tools.jackson.core.JacksonException.class);
        }
    }

    @Test
    void strictParsersPreserveSchemaDecimalPrecision() throws Exception {
        String schema="{\"minimum\":0.123456789012345678,\"maximum\":1e400}";
        for(var mapper:java.util.List.of(JsonContractSupport.strictMapper(),JsonContractSupport.strictCopy(new tools.jackson.databind.json.JsonMapper()))) {
            var tree=mapper.readTree(schema);
            assertThat(tree.get("minimum").decimalValue()).isEqualByComparingTo("0.123456789012345678");
            assertThat(tree.get("maximum").decimalValue()).isEqualByComparingTo("1e400");
        }
    }

    @Test
    void strictCopyDoesNotMutateTheCallersMapper() throws Exception {
        var original = tools.jackson.databind.json.JsonMapper.builder()
                .withCoercionConfig(tools.jackson.databind.type.LogicalType.Textual,
                        config -> config.setCoercion(tools.jackson.databind.cfg.CoercionInputShape.Integer,
                                tools.jackson.databind.cfg.CoercionAction.TryConvert)).build();
        var strict = JsonContractSupport.strictCopy(original);
        assertThatThrownBy(() -> strict.readValue("{\"code\":12,\"count\":1,\"mode\":\"ACTIVE\"}", Contract.class))
                .isInstanceOf(tools.jackson.core.JacksonException.class);
        assertThat(original.readValue("{\"code\":12,\"count\":1,\"mode\":\"ACTIVE\"}", Contract.class).code()).isEqualTo("12");
    }
}
