package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

final class ContractSigningDomainSupport {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{0,79}$");

    private ContractSigningDomainSupport() {
    }

    static Long requirePositive(Long value, String fieldName) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    static long requireNonNegative(long value, String fieldName) {
        if (value < 0) {
            throw new IllegalArgumentException(fieldName + " must not be negative");
        }
        return value;
    }

    static String normalizeCode(String value, String fieldName) {
        String normalized = requireText(value, fieldName).toUpperCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException(fieldName + " has an invalid format");
        }
        return normalized;
    }

    static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }

    static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static Instant requireInstant(Instant value, String fieldName) {
        return Objects.requireNonNull(value, fieldName + " must not be null");
    }

    static void requireChronology(Instant createdAt, Instant updatedAt) {
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not be before createdAt");
        }
    }

    static Instant requireTransitionTime(Instant transitionAt, Instant currentUpdatedAt) {
        Instant required = requireInstant(transitionAt, "transitionAt");
        if (required.isBefore(currentUpdatedAt)) {
            throw new IllegalArgumentException("transitionAt must not be before updatedAt");
        }
        return required;
    }

    static Map<String, Object> immutableSnapshot(Map<String, ?> source) {
        var snapshot = io.saasforge.common.json.JsonContractSupport.canonicalImmutableMap(source, "contract snapshot");
        validateSnapshotKeys(snapshot); return snapshot;
    }

    static List<Map<String, Object>> immutableSnapshotList(Collection<? extends Map<String, ?>> source) {
        Objects.requireNonNull(source, "snapshot list must not be null");
        List<Map<String, Object>> copy = new ArrayList<>(source.size());
        for (Map<String, ?> item : source) {
            copy.add(immutableSnapshot(Objects.requireNonNull(item, "snapshot item must not be null")));
        }
        return Collections.unmodifiableList(copy);
    }

    private static void validateSnapshotKeys(Object value) {
        if (value instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (entry.getKey().toString().toLowerCase(Locale.ROOT).startsWith("provider"))
                    throw new IllegalArgumentException("provider fields are not allowed in contract snapshots");
                validateSnapshotKeys(entry.getValue());
            }
        } else if (value instanceof List<?> list) {
            list.forEach(ContractSigningDomainSupport::validateSnapshotKeys);
        }
    }
}
