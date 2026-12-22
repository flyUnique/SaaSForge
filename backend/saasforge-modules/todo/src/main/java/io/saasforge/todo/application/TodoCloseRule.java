package io.saasforge.todo.application;

import java.util.Objects;

public record TodoCloseRule(String eventType, String bizType) {

    public TodoCloseRule {
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(bizType, "bizType must not be null");
        if (eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
        if (bizType.isBlank()) {
            throw new IllegalArgumentException("bizType must not be blank");
        }
    }
}
