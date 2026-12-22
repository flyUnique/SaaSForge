package io.saasforge.agent.core.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class AgentContracts {

    /** A cursor query may read one extra row beyond the 500 returned to the caller. */
    public static final int MAX_CURSOR_FETCH_SIZE = 501;
    public static final int MAX_SESSION_SOURCES = 4096;
    private static final String LOWERCASE_HEX_64 = "^[0-9a-f]{64}$";

    private AgentContracts() {}

    public static int capCursorFetchLimit(int requested) {
        return Math.min(requirePositive(requested, "limit"), MAX_CURSOR_FETCH_SIZE);
    }

    public static Long requirePositiveId(Long value, String field) {
        if (value == null || value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static int requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static long requirePositive(long value, String field) {
        if (value <= 0L) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static BigDecimal requirePositive(BigDecimal value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static BigDecimal requireNonNegative(BigDecimal value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (value.signum() < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return value;
    }

    public static long requireNonNegative(long value, String field) {
        if (value < 0L) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return value;
    }

    public static int requireNonNegative(int value, String field) {
        if (value < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return value;
    }

    public static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    public static String requireLowercaseHex64(String value, String field) {
        value = requireNonBlank(value, field);
        if (!value.matches(LOWERCASE_HEX_64)) {
            throw new IllegalArgumentException(field + " must be a lowercase 64-hex digest");
        }
        return value;
    }

    public static String requireSafeCode(String value, String field) {
        String code = requireNonBlank(value, field);
        if (!code.matches("^[A-Z0-9_]{3,100}$")) {
            throw new IllegalArgumentException(field + " must be a stable uppercase safe code");
        }
        return code;
    }

    public static Instant requireInstant(Instant value, String field) {
        return Objects.requireNonNull(value, field + " must not be null");
    }

    public static <T> List<T> copyList(List<T> values, String field) {
        Objects.requireNonNull(values, field + " must not be null");
        values.forEach(value -> Objects.requireNonNull(value, field + " must not contain null"));
        return List.copyOf(values);
    }

    public static Set<String> copySortedNonBlankStrings(Set<String> values, String field) {
        Objects.requireNonNull(values, field + " must not be null");
        if (values.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        LinkedHashSet<String> sorted =
                values.stream()
                        .map(value -> requireNonBlank(value, field + " value"))
                        .sorted()
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        return Collections.unmodifiableSet(sorted);
    }

    public static <E extends Enum<E>> Set<E> copySortedEnums(Set<E> values, String field) {
        Objects.requireNonNull(values, field + " must not be null");
        if (values.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        LinkedHashSet<E> sorted =
                values.stream()
                        .map(
                                value ->
                                        Objects.requireNonNull(
                                                value, field + " must not contain null"))
                        .sorted(Comparator.comparing(Enum::name))
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(sorted);
    }
}
