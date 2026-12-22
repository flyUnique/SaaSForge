package io.saasforge.common.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LongValueContractTest {
    @Test
    void preservesMaximumLongAndExplicitZeroCounter() {
        assertThat(LongValueContract.positiveString("9223372036854775807", "id")).isEqualTo(Long.MAX_VALUE);
        assertThat(LongValueContract.nonNegativeString("0", "version")).isZero();
        assertThat(LongValueContract.nonNegativeNumber(BigInteger.valueOf(Long.MAX_VALUE), "version")).isEqualTo(Long.MAX_VALUE);
        assertThat(LongValueContract.nonNegativeNumber(0, "version")).isZero();
    }

    @ParameterizedTest
    @MethodSource("invalidIds")
    void rejectsNonCanonicalPositiveIds(Object value) {
        assertThatThrownBy(() -> LongValueContract.positiveString(value, "id")).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Object> invalidIds() {
        return Stream.of(null, 1, 1L, 1.0, "", "0", "-1", "+1", "01", " 1", "1 ",
                "1e0", "9223372036854775808", "10000000000000000000000000");
    }

    @ParameterizedTest
    @MethodSource("invalidNumbers")
    void rejectsNonIntegralOrOutOfRangeNumericCounters(Object value) {
        assertThatThrownBy(() -> LongValueContract.nonNegativeNumber(value, "version")).isInstanceOf(IllegalArgumentException.class);
    }

    static Stream<Object> invalidNumbers() {
        return Stream.of(null, "1", 1.0, 1.9, new BigDecimal("1"), -1L,
                BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));
    }
}
