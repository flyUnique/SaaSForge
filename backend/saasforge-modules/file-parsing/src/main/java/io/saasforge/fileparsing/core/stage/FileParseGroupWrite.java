package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseGroupState;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

public record FileParseGroupWrite(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String groupCode,
        String groupType,
        int groupOrder,
        FileParseGroupState state,
        BigDecimal confidence,
        Map<String, Object> safeSummary,
        String actorType,
        Long actorId,
        String actorRef
) {

    public FileParseGroupWrite {
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        groupCode = requireText(groupCode, "groupCode");
        groupType = requireText(groupType, "groupType");
        if (groupOrder < 0) {
            throw new IllegalArgumentException("groupOrder must not be negative");
        }
        state = Objects.requireNonNull(state, "state must not be null");
        if (confidence != null && (confidence.signum() < 0 || confidence.compareTo(BigDecimal.ONE) > 0)) {
            throw new IllegalArgumentException("confidence must be between zero and one");
        }
        safeSummary = safeSummary == null ? Map.of() : Map.copyOf(safeSummary);
        actorType = requireText(actorType, "actorType");
        actorRef = optionalText(actorRef, "actorRef");
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String optionalText(String value, String name) {
        if (value != null && (value.isBlank() || !value.equals(value.trim()))) {
            throw new IllegalArgumentException(name + " must not be blank when present");
        }
        return value;
    }
}
