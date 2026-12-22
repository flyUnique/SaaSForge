package io.saasforge.bi.adapter.cache.caffeine;

import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRow;
import io.saasforge.bi.application.port.BiScalar;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

public final class BiCacheWeight {

    private BiCacheWeight() {
    }

    public static int weigh(BiDatasetQueryResult result) {
        Objects.requireNonNull(result, "result");
        long total = 0L;
        for (String column : result.columns()) {
            total = add(total, bytes(column));
        }
        for (BiDatasetRow row : result.rows()) {
            for (BiScalar scalar : row.values().values()) {
                total = add(total, scalarWeight(scalar));
            }
        }
        return total > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) total;
    }

    public static int cellCount(BiDatasetQueryResult result) {
        Objects.requireNonNull(result, "result");
        long cells = Math.multiplyExact(
                (long) result.columns().size(), (long) result.rows().size());
        return cells > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) cells;
    }

    private static long scalarWeight(BiScalar scalar) {
        Objects.requireNonNull(scalar, "scalar");
        return switch (scalar.type()) {
            case NULL -> 1L;
            case STRING -> bytes((String) scalar.value());
            case BOOLEAN -> bytes(Boolean.toString((Boolean) scalar.value()));
            case INTEGER -> bytes(Long.toString((Long) scalar.value()));
            case DECIMAL -> bytes(((BigDecimal) scalar.value()).toString());
            case DATE, INSTANT -> bytes(scalar.value().toString());
        };
    }

    private static long bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    private static long add(long left, long right) {
        long result = left + right;
        if (result < 0L || result > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        return result;
    }
}
