package io.saasforge.dataexchange.application.export;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExportJobPayloadTest {
    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsNoncanonicalFrozenVersionIds(Object value) {
        for (String key : java.util.List.of("templateVersionId", "queryVersionId", "dataSourceVersionId")) {
            var payload = new LinkedHashMap<>(accepted().toPayload());
            payload.put(key, value);
            assertThatThrownBy(() -> ExportJobPayload.fromPayload(payload)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void roundTripsExactAcceptedReferencesAndParameters() {
        assertThat(ExportJobPayload.fromPayload(accepted().toPayload())).isEqualTo(accepted());
    }

    private static ExportJobPayload accepted() {
        return new ExportJobPayload(Long.MAX_VALUE, "a".repeat(64), 502L, "b".repeat(64), 503L,
                "c".repeat(64), "d".repeat(64), "XLSX", Map.of("period", "2026-10"));
    }

    private static java.util.stream.Stream<Object> invalidIds() {
        return java.util.stream.Stream.of(1, 1L, 1.9d, new java.math.BigDecimal("1.9"),
                new java.math.BigInteger("18446744073709551617"), "01", "+1", " 1", "1 ", "0", "-1",
                "9223372036854775808", true, "");
    }
}
