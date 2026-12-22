package io.saasforge.scheduledtask.core.service;

import java.util.Map;
import java.util.Objects;

public record ScheduledTaskDirectResult(Map<String, Object> summary) {

    public ScheduledTaskDirectResult {
        summary = Map.copyOf(Objects.requireNonNull(summary, "summary must not be null"));
    }

    public static ScheduledTaskDirectResult empty() {
        return new ScheduledTaskDirectResult(Map.of());
    }
}
