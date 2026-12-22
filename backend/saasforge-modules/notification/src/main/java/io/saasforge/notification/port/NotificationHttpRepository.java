package io.saasforge.notification.port;

import io.saasforge.notification.domain.http.NotificationHttpAttempt;
import io.saasforge.notification.domain.http.NotificationHttpDelivery;
import io.saasforge.notification.domain.http.NotificationHttpReconciliation;
import java.util.List;
import java.util.Optional;

/** Every read and mutation explicitly carries trusted App and tenant scope. */
public interface NotificationHttpRepository {
    record JobBinding(Long deliveryId, Long activeJobId) {}

    List<JobBinding> findJobBindings(Long appId, Long tenantId, List<Long> deliveryIds);

    Optional<NotificationHttpDelivery> findDelivery(Long appId, Long tenantId, Long deliveryId);
    Optional<NotificationHttpDelivery> lockDelivery(Long appId, Long tenantId, Long deliveryId);
    void insertDelivery(NotificationHttpDelivery binding);
    void updateDelivery(NotificationHttpDelivery binding, long expectedVersion);
    List<NotificationHttpAttempt> attempts(Long appId, Long tenantId, Long bindingId);
    void insertAttempt(NotificationHttpAttempt attempt);
    void updateAttempt(NotificationHttpAttempt attempt, io.saasforge.notification.domain.http.NotificationHttpPhase expectedPhase);
    Optional<NotificationHttpReconciliation> findAction(Long appId, Long tenantId, Long bindingId, String actionKey);
    List<NotificationHttpReconciliation> actions(Long appId, Long tenantId, Long bindingId);
    void insertAction(NotificationHttpReconciliation action);
}
