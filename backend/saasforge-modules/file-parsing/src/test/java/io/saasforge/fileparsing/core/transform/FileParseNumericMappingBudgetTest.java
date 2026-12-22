package io.saasforge.fileparsing.core.transform;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FileParseNumericMappingBudgetTest {
    private final JsonMapper mapper = new JsonMapper();
    private final FileParseTransformEngine engine = new FileParseTransformEngine(mapper);

    @Test
    void rejectsTinySourceWithHugePositiveExponent() {
        blocked("1e2000000", null, "decimal");
        blocked("-1e2000000", null, "decimal");
    }

    @Test
    void rejectsTinySourceWithHugeNegativeExponent() {
        blocked("1e-2000000", null, "decimal");
        blocked("-1e-2000000", null, "decimal");
    }

    @Test
    void checksTheScaledResultBeforeCanonicalExpansion() {
        blocked("1e1000000", "1e1000000", "decimal");
        blocked("1e-1000000", "1e-1000000", "decimal");
    }

    @Test
    void validatesFactorBeforeAZeroSourceCouldHideItsUnboundedExpansion() {
        blocked("0", "1e2000000", "decimal");
        blocked("0", "1e-2000000", "decimal");
    }

    @Test
    void validatesSourceBeforeAZeroFactorCouldHideItsUnboundedExpansion() {
        blocked("1e2000000", "0", "decimal");
        blocked("1e-2000000", "0", "decimal");
    }

    @Test
    void boundsPositiveExponentsBeforeExactIntegerMaterialization() {
        // Run only with the budget guard installed: the old branch eagerly materialized the huge integer.
        blocked("1e2000000", null, "integer");
        blocked("-1e2000000", null, "integer");
        blocked("1e1000000", "1e1000000", "integer");
    }

    @Test
    void preservesExactHighPrecisionDecimalAfterUnitConversion() {
        var result = map("123456789012345678901234567890.1234567890123456789", "0.01", "decimal");
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().path("amount").decimalValue())
                .isEqualByComparingTo(new BigDecimal("1234567890123456789012345678.901234567890123456789"));
        assertThat(result.transformations()).hasSize(1);
    }

    @Test
    void preservesExactIntegerAfterUnitConversionAndOrdinaryExponentInput() {
        var scaled = map("12.34", "100", "integer");
        assertThat(scaled.problems()).isEmpty();
        assertThat(scaled.value().path("amount").bigIntegerValue().toString()).isEqualTo("1234");
        var exponent = map("1e20", null, "integer");
        assertThat(exponent.problems()).isEmpty();
        assertThat(exponent.value().path("amount").bigIntegerValue().toString()).isEqualTo("100000000000000000000");
    }

    private void blocked(String source, String factor, String type) {
        var result = map(source, factor, type);
        assertThat(result.problems()).singleElement().satisfies(problem -> {
            assertThat(problem.code()).isEqualTo("MAPPING_INVALID_VALUE");
            assertThat(problem.path()).isEqualTo("/amount");
            assertThat(problem.blocking()).isTrue();
        });
        assertThat(result.value().has("amount")).isFalse();
        assertThat(result.transformations()).isEmpty();
    }

    private FileParseTransformEngine.Result map(String source, String factor, String type) {
        var rules = mapper.createObjectNode().put("version", "1");
        var field = rules.putArray("fields").addObject().put("source", "/amount").put("target", "/amount").put("type", type);
        if (factor != null) field.put("factor", factor);
        return engine.map(mapper.createObjectNode().put("amount", source), rules);
    }
}
