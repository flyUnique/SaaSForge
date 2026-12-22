package io.saasforge.app.reporting.web;

import tools.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReportingDecimalTransportTest {
    @Test
    void runtimeDecimalIsAStringWithoutChangingCanonicalDomainSerialization() throws Exception {
        ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
        var value = new BigDecimal("9007199254740993.125");
        var tree = mapper.readTree(mapper.writeValueAsString(new ReportingWebMapper.NumberScalarView("NUMBER", value)));
        assertThat(tree.get("value").isTextual()).isTrue();
        assertThat(tree.get("value").textValue()).isEqualTo("9007199254740993.125");
        assertThat(mapper.valueToTree(new io.saasforge.reporting.domain.formula.ReportScalar.NumberValue(value))
                .get("value").isNumber()).isTrue();
    }
}
