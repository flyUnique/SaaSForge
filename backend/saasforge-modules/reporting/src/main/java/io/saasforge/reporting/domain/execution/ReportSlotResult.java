package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.definition.ReportSlotType;

import java.util.Objects;

public record ReportSlotResult(String slotKey, ReportSlotType type, Object value) {
    public ReportSlotResult {
        slotKey = Objects.requireNonNull(slotKey);
        type = Objects.requireNonNull(type);
        value = Objects.requireNonNull(value);
        if (value instanceof ReportNodeValue) {
            throw new IllegalArgumentException("slot result must not expose internal node values");
        }
    }
}
