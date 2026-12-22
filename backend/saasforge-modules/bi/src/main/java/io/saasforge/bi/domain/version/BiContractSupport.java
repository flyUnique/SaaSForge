package io.saasforge.bi.domain.version;

import java.time.Instant;
import java.util.Objects;

public final class BiContractSupport {

    private BiContractSupport() {
    }

    public static Long requirePositive(Long value, String name) {
        Objects.requireNonNull(value, name);
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    public static int requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    public static long requireNonNegative(long value, String name) {
        if (value < 0) {
            throw new IllegalArgumentException(name + " must not be negative");
        }
        return value;
    }

    public static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        if (!value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be trimmed");
        }
        return value;
    }

    public static String requireCode(String value, String name) {
        requireText(value, name);
        if (!value.matches("[A-Z][A-Z0-9_]*")) {
            throw new IllegalArgumentException(name
                    + " must contain only uppercase letters, digits, and underscores");
        }
        return value;
    }

    public static Instant requireInstant(Instant value, String name) {
        return Objects.requireNonNull(value, name);
    }

    public static String requireDigest(String value, String name) {
        Objects.requireNonNull(value, name);
        if (!value.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException(name + " must be a lowercase SHA-256 value");
        }
        return value;
    }

    public static void requireValidation(
            String contentDigest,
            BiValidationResult validation,
            BiVersionStatus status
    ) {
        if (validation != null && validation.validatedDigest() != null
                && !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalArgumentException("validatedDigest must match contentDigest");
        }
        if (status != BiVersionStatus.DRAFT
                && (validation == null || !validation.valid())) {
            throw new IllegalArgumentException(
                    "published or archived version requires successful validation");
        }
    }
}
