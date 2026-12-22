package io.saasforge.bi.adapter.persistence.mybatis;

import java.time.Instant;
import java.util.Objects;

public final class BiRepositoryArguments {

    private BiRepositoryArguments() {
    }

    public static Long requireId(Long value, String field) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(field + " must be positive");
        }
        return value;
    }

    public static Instant requireInstant(Instant value, String field) {
        return Objects.requireNonNull(value, field + " must not be null");
    }

    public static String keyword(String value) {
        return value == null || value.isBlank() ? null : value.trim().toLowerCase();
    }

    public static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }

    public static void requirePage(int offset, int limit) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
    }

    public static long requireVersion(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("expectedVersionNo must not be negative");
        }
        return value;
    }
}
