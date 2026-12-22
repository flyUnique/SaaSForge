package io.saasforge.fileparsing.core.stage;

import java.util.Map;

public record FileParseExecutionPlan(
        String policyCode,
        FileParseExecutionTarget target,
        Map<String, Object> safeParameters
) {

    public FileParseExecutionPlan {
        requireText(policyCode, "policyCode must not be blank");
        if (target == null) {
            throw new IllegalArgumentException("target must not be null");
        }
        safeParameters = safeParameters == null ? Map.of() : Map.copyOf(safeParameters);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
