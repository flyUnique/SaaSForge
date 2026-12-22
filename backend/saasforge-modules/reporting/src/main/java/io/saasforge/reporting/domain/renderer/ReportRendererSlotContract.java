package io.saasforge.reporting.domain.renderer;

import io.saasforge.reporting.domain.definition.ReportSlotType;

import java.util.Objects;

public record ReportRendererSlotContract(String slotKey, ReportSlotType slotType) {

    public ReportRendererSlotContract {
        if (slotKey == null || !slotKey.matches("[a-z][a-z0-9_]{0,63}")) {
            throw new IllegalArgumentException("slotKey must match [a-z][a-z0-9_]{0,63}");
        }
        slotType = Objects.requireNonNull(slotType, "slotType");
    }
}
