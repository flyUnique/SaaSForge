package io.saasforge.common.json;

import tools.jackson.databind.DeserializationFeature;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonContractCanonicalizationTest {
    @Test void postgresIntegralExponentFormsAndLargeIdsHaveTheSameExactCanonicalValue() throws Exception {
        var parser = JsonContractSupport.strictMapper().rebuild().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS).build();
        String first = JsonContractSupport.canonicalJson(parser.readTree("{\"id\":90071992547409930,\"version\":10,\"nested\":[-0.0,123.4500]}"));
        String second = JsonContractSupport.canonicalJson(parser.readTree("{\"nested\":[0,123.45],\"version\":1E+1,\"id\":9.007199254740993E+16}"));
        assertThat(first).isEqualTo(second).isEqualTo("{\"id\":90071992547409930,\"nested\":[0,123.45],\"version\":10}");
    }
}
