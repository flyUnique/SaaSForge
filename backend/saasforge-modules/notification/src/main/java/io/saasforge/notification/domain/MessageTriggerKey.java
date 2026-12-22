package io.saasforge.notification.domain;

import io.saasforge.event.action.ActionOutcome;

import java.util.Objects;

public record MessageTriggerKey(
        MessageTriggerKind kind,
        String code,
        int schemaVersion,
        String outcome
) {

    public MessageTriggerKey {
        Objects.requireNonNull(kind, "kind must not be null");
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code must not be blank");
        }
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        if (kind == MessageTriggerKind.EVENT && outcome != null) {
            throw new IllegalArgumentException("event trigger must not declare outcome");
        }
        if (kind == MessageTriggerKind.ACTION && !ActionOutcome.SUCCEEDED.name().equals(outcome)) {
            throw new IllegalArgumentException("action outcome must be SUCCEEDED");
        }
    }

    public static MessageTriggerKey event(String eventType, int schemaVersion) {
        return new MessageTriggerKey(MessageTriggerKind.EVENT, eventType, schemaVersion, null);
    }

    public static MessageTriggerKey action(String actionCode, ActionOutcome outcome, int schemaVersion) {
        Objects.requireNonNull(outcome, "outcome must not be null");
        return new MessageTriggerKey(MessageTriggerKind.ACTION, actionCode, schemaVersion, outcome.name());
    }
}
