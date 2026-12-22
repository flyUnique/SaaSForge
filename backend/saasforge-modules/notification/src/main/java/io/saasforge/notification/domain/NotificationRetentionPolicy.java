package io.saasforge.notification.domain;

import io.saasforge.retention.core.RetentionClass;

import java.util.Objects;

public final class NotificationRetentionPolicy {

    private NotificationRetentionPolicy() {
    }

    public static RetentionClass classify(MessageType messageType) {
        return switch (Objects.requireNonNull(messageType, "messageType must not be null")) {
            case OPERATIONS, VERIFICATION, TRANSACTIONAL -> RetentionClass.OPERATIONAL;
            case SECURITY -> RetentionClass.SECURITY;
            case COMPLIANCE -> RetentionClass.REGULATED;
        };
    }

    public static boolean isTerminal(MessageRequestStatus status) {
        return switch (Objects.requireNonNull(status, "status must not be null")) {
            case COMPLETED, PARTIAL_FAILED, FAILED, CANCELLED -> true;
            case CREATED, RENDERED, DISPATCHING -> false;
        };
    }
}
