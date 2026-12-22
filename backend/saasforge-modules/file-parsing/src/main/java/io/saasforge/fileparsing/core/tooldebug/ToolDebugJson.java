package io.saasforge.fileparsing.core.tooldebug;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Checks the whole expanded value before the shared canonical writer can allocate decimal text. */
public final class ToolDebugJson {
    private ToolDebugJson() { }

    public static byte[] canonicalBytes(JsonNode value, int maximumBytes) {
        if (maximumBytes < 1 || maximumBytes > 64 * 1024 * 1024) throw rejected();
        measure(Objects.requireNonNull(value), new Budget(maximumBytes), 0);
        byte[] bytes = JsonContractSupport.canonicalJson(value).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maximumBytes) throw rejected();
        return bytes;
    }

    public static String sha256Hex(JsonNode value, int maximumBytes) {
        return Sha256Digests.bytes(canonicalBytes(value, maximumBytes));
    }

    private static void measure(JsonNode value, Budget budget, int depth) {
        if (depth > 128) throw rejected();
        if (value.isObject()) {
            budget.add(2);
            boolean first = true;
            for (var entry : value.properties()) {
                budget.add(first ? 1 : 2); // colon and, after the first field, comma
                first = false;
                string(entry.getKey(), budget);
                measure(entry.getValue(), budget, depth + 1);
            }
        } else if (value.isArray()) {
            budget.add(2);
            boolean first = true;
            for (var element : value) {
                if (!first) budget.add(1);
                first = false;
                measure(element, budget, depth + 1);
            }
        } else if (value.isTextual()) {
            string(value.textValue(), budget);
        } else if (value.isIntegralNumber()) {
            var integer = value.bigIntegerValue();
            // This upper bound prevents an enormous computed integer from reaching toString().
            long upper = ((long) integer.bitLength() * 30103L) / 100000L + 2L;
            if (upper > budget.maximum + 2L) throw rejected();
            budget.add(integer.toString().length());
        } else if (value.isFloatingPointNumber()) {
            var decimal = value.decimalValue();
            if (decimal.signum() == 0) {
                budget.add(1);
            } else {
                decimal = decimal.stripTrailingZeros();
                long scale = decimal.scale();
                long precision = decimal.precision();
                long length = scale <= 0 ? precision - scale : scale < precision ? precision + 1 : scale + 2;
                budget.add(length + (decimal.signum() < 0 ? 1 : 0));
            }
        } else if (value.isBoolean()) {
            budget.add(value.booleanValue() ? 4 : 5);
        } else if (value.isNull()) {
            budget.add(4);
        } else {
            throw rejected();
        }
    }

    private static void string(String text, Budget budget) {
        budget.add(2);
        for (int index = 0; index < text.length(); index++) {
            char value = text.charAt(index);
            if (value == '"' || value == '\\' || value == '\b' || value == '\f' || value == '\n' || value == '\r' || value == '\t') {
                budget.add(2);
            } else if (value < 0x20) {
                budget.add(6);
            } else if (Character.isHighSurrogate(value) && index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1))) {
                budget.add(4);
                index++;
            } else if (Character.isSurrogate(value)) {
                budget.add(6);
            } else {
                budget.add(value < 0x80 ? 1 : value < 0x800 ? 2 : 3);
            }
        }
    }

    private static IllegalArgumentException rejected() {
        return new IllegalArgumentException("TOOL_DEBUG_JSON_BUDGET_EXCEEDED");
    }

    private static final class Budget {
        private final long maximum;
        private long remaining;
        private Budget(int maximum) { this.maximum = maximum; this.remaining = maximum; }
        private void add(long size) {
            if (size < 0 || size > remaining) throw rejected();
            remaining -= size;
        }
    }
}
