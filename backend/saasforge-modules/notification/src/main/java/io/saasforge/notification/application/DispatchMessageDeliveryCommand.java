package io.saasforge.notification.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.notification.port.NotificationProviderExecution.JobAttempt;

import java.util.Objects;

public record DispatchMessageDeliveryCommand(
        SecurityContext context,
        Long deliveryId,
        String providerSignNameOverride,
        io.saasforge.notification.domain.http.NotificationDeliveryExecution execution,
        JobAttempt providerAttempt
) {

    public DispatchMessageDeliveryCommand(SecurityContext context, Long deliveryId, String providerSignNameOverride,
            io.saasforge.notification.domain.http.NotificationDeliveryExecution execution) {
        this(context, deliveryId, providerSignNameOverride, execution, null);
    }

    public DispatchMessageDeliveryCommand(SecurityContext context, Long deliveryId, String providerSignNameOverride) {
        this(context, deliveryId, providerSignNameOverride, null, null);
    }

    public DispatchMessageDeliveryCommand(SecurityContext context, Long deliveryId) {
        this(context, deliveryId, null);
    }

    public DispatchMessageDeliveryCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(deliveryId, "deliveryId must not be null");
        if (providerSignNameOverride != null && providerSignNameOverride.isBlank()) {
            providerSignNameOverride = null;
        }
    }
}
