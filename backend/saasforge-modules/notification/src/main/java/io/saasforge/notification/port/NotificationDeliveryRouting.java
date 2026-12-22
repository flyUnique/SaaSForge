package io.saasforge.notification.port;

import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.notification.domain.NotificationMqTargetCode;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** New-admission routing; accepted jobs retain their own mode and exact target. */
@FunctionalInterface
public interface NotificationDeliveryRouting {
    AsyncJobTriggerMode resolve(SecurityContext context, String mqBindingCode);

    /** Standalone notification installations without an MQ bridge expose only thread execution. */
    static NotificationDeliveryRouting threadOnly() {
        return (context, code) -> {
            Objects.requireNonNull(context, "trusted scheduling context required");
            if (NotificationMqTargetCode.optional(code) != null) {
                throw new IllegalArgumentException("NOTIFICATION_MQ_ROUTING_UNAVAILABLE");
            }
            return AsyncJobTriggerMode.THREAD;
        };
    }
}
