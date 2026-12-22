package io.saasforge.app.bi.web;

import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BiScalarWebJsonTest {
    private final JsonMapper web = WebJsonMapper.copyOf(JsonMapper.builder().findAndAddModules().build(),
            new WebDateTimeProperties());
    private static final String DECIMAL = "9007199254740993.123456789012345678901234567890";

    @Test
    void nativeDatasetResultRoundTripsExactScalarCarriersAndExistingDateTimeFormat() {
        var expected = new BiDatasetQueryResult(List.of("amount", "id", "date", "seen", "empty", "label", "active"), List.of(new BiDatasetRow(Map.of(
                "amount", new BiScalar(BiScalarType.DECIMAL, new BigDecimal(DECIMAL)),
                "id", new BiScalar(BiScalarType.INTEGER, Long.MAX_VALUE),
                "date", new BiScalar(BiScalarType.DATE, LocalDate.parse("2026-11-08")),
                "seen", new BiScalar(BiScalarType.INSTANT, Instant.parse("2026-11-08T15:00:00Z")),
                "label", new BiScalar(BiScalarType.STRING, "  preserved label  "),
                "active", new BiScalar(BiScalarType.BOOLEAN, true),
                "empty", new BiScalar(BiScalarType.NULL, null)))), Instant.parse("2026-11-08T15:00:00Z"));
        String wire = web.writeValueAsString(expected);
        var tree = web.readTree(wire);
        assertThat(tree.at("/rows/0/values/amount/value").isTextual()).isTrue();
        assertThat(tree.at("/rows/0/values/amount/value").asText()).isEqualTo(DECIMAL);
        assertThat(tree.at("/rows/0/values/id/value").asText()).isEqualTo("9223372036854775807");
        assertThat(tree.at("/rows/0/values/date/value").asText()).isEqualTo("2026-11-08");
        assertThat(tree.at("/rows/0/values/seen/value").asText()).isEqualTo("2026-11-08 23:00:00");
        assertThat(web.readValue(wire, BiDatasetQueryResult.class)).isEqualTo(expected);
    }

    @Test
    void numericTokensAreReadExactlyWithoutDoubleOrIntegerCoercion() {
        BiScalar decimal = web.readValue("{\"type\":\"DECIMAL\",\"value\":" + DECIMAL + "}", BiScalar.class);
        BiScalar integer = web.readValue("{\"value\":9223372036854775807,\"type\":\"INTEGER\"}", BiScalar.class);
        assertThat(decimal.value()).isEqualTo(new BigDecimal(DECIMAL));
        assertThat(integer.value()).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void instantDataRetainsSubsecondPrecisionAcrossBrowserRoundTrip() {
        var expected = new BiScalar(BiScalarType.INSTANT, Instant.parse("2026-11-08T15:00:00.123456789Z"));
        assertThat(web.readValue(web.writeValueAsString(expected), BiScalar.class)).isEqualTo(expected);
    }

    @Test
    void exponentNotationKeepsExactDecimalTransportBounded() {
        var expected = new BiScalar(BiScalarType.DECIMAL, new BigDecimal("1E+1000"));
        String wire = web.writeValueAsString(expected);
        assertThat(wire).hasSizeLessThan(80);
        assertThat(web.readValue(wire, BiScalar.class)).isEqualTo(expected);
    }

    @Test
    void rejectsOverflowFractionalIntegersAndWrongTypedCarriers() {
        for (String invalid : List.of(
                "{\"type\":\"INTEGER\",\"value\":\"9223372036854775808\"}",
                "{\"type\":\"INTEGER\",\"value\":1.5}",
                "{\"type\":\"DECIMAL\",\"value\":true}",
                "{\"type\":\"BOOLEAN\",\"value\":\"true\"}",
                "{\"type\":\"STRING\",\"value\":123}",
                "{\"type\":\"NULL\",\"value\":\"\"}",
                "{\"type\":\"DATE\",\"value\":\"2026-13-08\"}",
                "{\"type\":\"DECIMAL\",\"value\":\"1.2\",\"actorId\":\"1\"}")) {
            assertThatThrownBy(() -> web.readValue(invalid, BiScalar.class)).isInstanceOf(RuntimeException.class);
        }
    }
}
