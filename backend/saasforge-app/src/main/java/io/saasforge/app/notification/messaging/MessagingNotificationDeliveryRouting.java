package io.saasforge.app.notification.messaging;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.error.ErrorType;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.notification.application.NotificationException;
import io.saasforge.notification.domain.NotificationMqTargetCode;
import io.saasforge.notification.port.NotificationDeliveryRouting;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class MessagingNotificationDeliveryRouting implements NotificationDeliveryRouting {
    private final MessagingBindingUseCatalog catalog;
    public MessagingNotificationDeliveryRouting(MessagingBindingUseCatalog catalog) { this.catalog = Objects.requireNonNull(catalog); }

    @Override public AsyncJobTriggerMode resolve(SecurityContext context, String mqBindingCode) {
        Objects.requireNonNull(context, "trusted scheduling context required");
        if (NotificationMqTargetCode.optional(mqBindingCode) != null) return AsyncJobTriggerMode.MQ;
        var selected = Objects.requireNonNull(catalog.lockDefaultSelection(context.appId(), "async-job"), "default lookup unavailable");
        return switch (selected.state()) {
            case UNCONFIGURED -> AsyncJobTriggerMode.THREAD;
            case AVAILABLE -> AsyncJobTriggerMode.MQ;
            case UNAVAILABLE -> throw new NotificationException(ErrorType.BUSINESS, "NOTIFICATION_MQ_DEFAULT_UNAVAILABLE", "应用默认 MQ 目标不可用，请恢复、改选或明确取消默认。");
        };
    }
}
