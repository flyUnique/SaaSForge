package io.saasforge.fileparsing.application.query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record FileParseGroupView(
        Long groupId,
        String groupCode,
        String groupType,
        int groupOrder,
        String state,
        BigDecimal confidence,
        Map<String, Object> safeSummary,
        Instant createdAt,
        Instant updatedAt
) {

    public FileParseGroupView {
        groupId = Objects.requireNonNull(groupId, "groupId must not be null");
        groupCode = requireText(groupCode, "groupCode");
        groupType = requireText(groupType, "groupType");
        state = requireText(state, "state");
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        updatedAt = Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
