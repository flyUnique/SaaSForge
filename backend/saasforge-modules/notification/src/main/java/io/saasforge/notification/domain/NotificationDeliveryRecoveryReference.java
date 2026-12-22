package io.saasforge.notification.domain;

/** Trusted persisted scope for a bounded system recovery scan. */
public record NotificationDeliveryRecoveryReference(Long tenantId, Long sourceAppId, Long deliveryId) {
}
