package io.saasforge.workflow.core.condition;

import io.saasforge.common.json.JsonValues;
import java.math.BigInteger;

/** Strict primitives shared by author and compiled condition boundaries. */
public final class WorkflowConditionValues {
    private WorkflowConditionValues() {
    }

    public static String key(Object value) {
        if (!(value instanceof String text) || text.isBlank() || !text.equals(text.strip())) {
            throw new IllegalArgumentException("Invalid condition key");
        }
        return JsonValues.requireValidUtf16(text, "condition key");
    }

    public static long integer(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("Invalid integral value");
        }
        Class<?> type = value.getClass();
        if (type == BigInteger.class) {
            return ((BigInteger) value).longValueExact();
        }
        if (type == Byte.class || type == Short.class || type == Integer.class || type == Long.class) {
            return ((Number) value).longValue();
        }
        throw new IllegalArgumentException("Invalid integral value");
    }

    public static int integer32(Object value) {
        return Math.toIntExact(integer(value));
    }
}
