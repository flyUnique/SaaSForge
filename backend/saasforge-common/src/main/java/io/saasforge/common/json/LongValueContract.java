package io.saasforge.common.json;

import java.math.BigInteger;

/** Explicit scalar contracts for persisted JSON and wire values; never coerces strings or numbers. */
public final class LongValueContract {
    private LongValueContract() {
    }

    public static Long positiveString(Object value, String name) {
        return decimalString(value, name, false);
    }

    public static Long nonNegativeString(Object value, String name) {
        return decimalString(value, name, true);
    }

    public static long nonNegativeNumber(Object value, String name) {
        long parsed;
        if (value instanceof Integer integer) {
            parsed = integer.longValue();
        } else if (value instanceof Long longValue) {
            parsed = longValue;
        } else if (value instanceof BigInteger integer) {
            try {
                parsed = integer.longValueExact();
            } catch (ArithmeticException outOfRange) {
                throw invalid(name, outOfRange);
            }
        } else {
            throw invalid(name, null);
        }
        if (parsed < 0) {
            throw invalid(name, null);
        }
        return parsed;
    }

    private static Long decimalString(Object value, String name, boolean allowZero) {
        if (!(value instanceof String text)
                || !(allowZero ? text.matches("0|[1-9][0-9]{0,18}") : text.matches("[1-9][0-9]{0,18}"))) {
            throw invalid(name, null);
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException outOfRange) {
            throw invalid(name, outOfRange);
        }
    }

    private static IllegalArgumentException invalid(String name, RuntimeException cause) {
        return new IllegalArgumentException(name + " does not satisfy its explicit long value contract", cause);
    }
}
