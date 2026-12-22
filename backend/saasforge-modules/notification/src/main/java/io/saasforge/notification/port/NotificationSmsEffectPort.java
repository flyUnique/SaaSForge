package io.saasforge.notification.port;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Reads independently owned native SMS effects, even when the original sender is unavailable. */
@FunctionalInterface
public interface NotificationSmsEffectPort {
    Optional<Effect> find(Long tenantId, Long sourceAppId, Long deliveryId, long deliveryVersion);

    default Optional<String> pinnedProviderRoute(Long tenantId, Long sourceAppId, Long deliveryId) {
        return Optional.empty();
    }

    record Effect(long deliveryVersion, Instant admittedAt, SendMessageResult confirmedResult) {
        public Effect {
            Objects.requireNonNull(admittedAt);
        }
    }

    static NotificationSmsEffectPort unavailable() {
        return (tenant, app, delivery, version) -> Optional.empty();
    }
}
