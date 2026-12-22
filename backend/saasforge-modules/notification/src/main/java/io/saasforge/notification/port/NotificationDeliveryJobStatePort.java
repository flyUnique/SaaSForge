package io.saasforge.notification.port;

import java.util.Optional;

public interface NotificationDeliveryJobStatePort {
    /** Revalidates the exact scoped task under its owning row lock in the application transaction. */
    Optional<StoppedJob> lockStoppedJob(Long tenantId, Long sourceAppId, Long deliveryId);

    record StoppedJob(Long jobId, String errorCode, String traceId) {
    }
}
