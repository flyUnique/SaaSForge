package io.saasforge.workflow.core.condition;

import io.saasforge.expression.policy.ExpressionHardLimits;
import io.saasforge.common.json.JsonValues;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;

/** JSON scalar to restricted SAFE_V1 literal, with bounds checked before decimal expansion. */
final class WorkflowConditionLiteral {
    private WorkflowConditionLiteral() {
    }

    static String emit(Object value, ExpressionHardLimits limits, Supplier<WorkflowConditionValidationException> invalid) {
        if (value == null) { return "nil"; }
        if (value instanceof Boolean bool) { return bool ? "true" : "false"; }
        if (value instanceof String text) { return string(text, limits, invalid); }
        Class<?> type = value.getClass();
        BigDecimal number;
        if (type == BigDecimal.class) {
            number = (BigDecimal) value;
        } else if (type == BigInteger.class) {
            number = new BigDecimal((BigInteger) value);
        } else if (type == Byte.class || type == Short.class || type == Integer.class || type == Long.class) {
            number = BigDecimal.valueOf(((Number) value).longValue());
        } else if (type == Double.class && Double.isFinite((Double) value)) {
            number = BigDecimal.valueOf((Double) value);
        } else if (type == Float.class && Float.isFinite((Float) value)) {
            number = new BigDecimal(Float.toString((Float) value));
        } else {
            throw invalid.get();
        }
        if (number.signum() == 0) { return "0"; }
        try {
            number = number.stripTrailingZeros();
            long precision = number.precision();
            long scale = number.scale();
            long length = scale <= 0 ? precision - scale : scale >= precision ? scale + 2 : precision + 1;
            length += number.signum() < 0 ? 1 : 0;
            if (length > limits.sourceBytes()) { throw invalid.get(); }
            return number.toPlainString();
        } catch (ArithmeticException ignored) {
            throw invalid.get();
        }
    }

    private static String string(String value, ExpressionHardLimits limits, Supplier<WorkflowConditionValidationException> invalid) {
        if (value.length() > limits.stringBytes() || value.length() > limits.sourceBytes() || value.contains("${")) {
            throw invalid.get();
        }
        try {
            JsonValues.requireValidUtf16(value, "literal");
        } catch (IllegalArgumentException ignored) {
            throw invalid.get();
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > limits.stringBytes()) { throw invalid.get(); }
        StringBuilder emitted = new StringBuilder("'");
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '\\' -> emitted.append("\\\\");
                case '\'' -> emitted.append("\\'");
                case '\n' -> emitted.append("\\n");
                case '\r' -> emitted.append("\\r");
                case '\t' -> emitted.append("\\t");
                default -> {
                    if (Character.isISOControl(current)) { throw invalid.get(); }
                    emitted.append(current);
                }
            }
            if (emitted.length() > limits.sourceBytes()) { throw invalid.get(); }
        }
        return emitted.append('\'').toString();
    }
}
