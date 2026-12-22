package io.saasforge.bi.adapter.cache.caffeine;

import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BiCacheWeightTest {

    private static final Instant NOW = Instant.parse("2026-08-13T00:00:00Z");

    @Test
    void weighsDeclaredColumnsAndScalarValuesByUtf8Representation() {
        BiDatasetQueryResult result = new BiDatasetQueryResult(
                List.of("region", "amount", "enabled", "day", "at", "nothing"),
                List.of(new BiDatasetRow(Map.of(
                        "region", scalar(BiScalarType.STRING, "香港"),
                        "amount", scalar(BiScalarType.DECIMAL, new BigDecimal("12.50")),
                        "enabled", scalar(BiScalarType.BOOLEAN, true),
                        "day", scalar(BiScalarType.DATE, LocalDate.parse("2026-08-13")),
                        "at", scalar(BiScalarType.INSTANT, NOW),
                        "nothing", scalar(BiScalarType.NULL, null)))),
                NOW);

        int expected = bytes("region") + bytes("amount") + bytes("enabled")
                + bytes("day") + bytes("at") + bytes("nothing")
                + bytes("香港") + bytes("12.50") + bytes("true")
                + bytes("2026-08-13") + bytes("2026-08-13T00:00:00Z") + 1;

        assertThat(BiCacheWeight.weigh(result)).isEqualTo(expected);
        assertThat(BiCacheWeight.cellCount(result)).isEqualTo(6);
    }

    @Test
    void saturatesWeightAtIntegerMaximumInsteadOfOverflowing() {
        String large = "x".repeat(4096);
        BiDatasetQueryResult result = new BiDatasetQueryResult(
                List.of("value"),
                java.util.stream.IntStream.range(0, 600_000)
                        .mapToObj(index -> new BiDatasetRow(Map.of(
                                "value", scalar(BiScalarType.STRING, large))))
                        .toList(),
                NOW);

        assertThat(BiCacheWeight.weigh(result)).isEqualTo(Integer.MAX_VALUE);
        assertThat(BiCacheWeight.cellCount(result)).isEqualTo(600_000);
    }

    @Test
    void decimalWeightUsesCompactRepresentationInsteadOfExpandingLargeExponents() {
        BiDatasetQueryResult result = new BiDatasetQueryResult(
                List.of("amount"),
                List.of(new BiDatasetRow(Map.of(
                        "amount", scalar(
                                BiScalarType.DECIMAL, new BigDecimal("1E+1000000"))))),
                NOW);

        assertThat(BiCacheWeight.weigh(result)).isEqualTo(bytes("amount") + bytes("1E+1000000"));
    }

    private static BiScalar scalar(BiScalarType type, Object value) {
        return new BiScalar(type, value);
    }

    private static int bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
