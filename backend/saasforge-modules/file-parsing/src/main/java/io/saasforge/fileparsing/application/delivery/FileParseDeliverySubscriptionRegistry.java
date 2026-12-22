package io.saasforge.fileparsing.application.delivery;

import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;

import java.util.List;
import java.util.Optional;

public interface FileParseDeliverySubscriptionRegistry {
    List<FileParseDeliverySubscription> subscriptions(Long appId, Long tenantId);

    default Optional<FileParseDeliverySubscription> find(Long appId, Long tenantId, Long id) {
        return subscriptions(appId, tenantId).stream().filter(subscription -> subscription.id().equals(id)).findFirst();
    }
}
