package io.saasforge.notification.application;

import java.util.Objects;

public record NotificationTriggerResult(
        NotificationTriggerStatus status,
        MessageRequestResult requestResult
) {

    public NotificationTriggerResult {
        Objects.requireNonNull(status, "status must not be null");
        if (status == NotificationTriggerStatus.CREATED || status == NotificationTriggerStatus.DUPLICATE) {
            Objects.requireNonNull(requestResult, "requestResult must not be null when matched");
        }
        if (status == NotificationTriggerStatus.NO_MATCH && requestResult != null) {
            throw new IllegalArgumentException("requestResult must be null when no route matches");
        }
    }

    public static NotificationTriggerResult noMatch() {
        return new NotificationTriggerResult(NotificationTriggerStatus.NO_MATCH, null);
    }

    public static NotificationTriggerResult created(MessageRequestResult result) {
        return new NotificationTriggerResult(NotificationTriggerStatus.CREATED, result);
    }

    public static NotificationTriggerResult duplicate(MessageRequestResult result) {
        return new NotificationTriggerResult(NotificationTriggerStatus.DUPLICATE, result);
    }
}
