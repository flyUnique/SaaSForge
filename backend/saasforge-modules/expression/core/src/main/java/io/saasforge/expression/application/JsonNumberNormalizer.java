package io.saasforge.expression.application;

import java.math.BigDecimal;
import java.math.BigInteger;

public final class JsonNumberNormalizer {
    private static final String UNKNOWN_NUMBER =
            "Only known immutable JSON numbers can be canonicalized";

    private JsonNumberNormalizer() {
    }

    public static BigDecimal normalize(Number number) {
        Class<?> numberType = number.getClass();
        BigDecimal normalized;
        if (numberType == BigDecimal.class) {
            normalized = (BigDecimal) number;
        } else if (numberType == BigInteger.class) {
            normalized = new BigDecimal((BigInteger) number);
        } else if (numberType == Byte.class) {
            normalized = BigDecimal.valueOf((Byte) number);
        } else if (numberType == Short.class) {
            normalized = BigDecimal.valueOf((Short) number);
        } else if (numberType == Integer.class) {
            normalized = BigDecimal.valueOf((Integer) number);
        } else if (numberType == Long.class) {
            normalized = BigDecimal.valueOf((Long) number);
        } else if (numberType == Float.class) {
            float value = (Float) number;
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite numbers are not JSON-safe");
            }
            normalized = new BigDecimal(Float.toString(value));
        } else if (numberType == Double.class) {
            double value = (Double) number;
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite numbers are not JSON-safe");
            }
            normalized = BigDecimal.valueOf(value);
        } else {
            throw new IllegalArgumentException(UNKNOWN_NUMBER);
        }
        return normalized.stripTrailingZeros();
    }
}
