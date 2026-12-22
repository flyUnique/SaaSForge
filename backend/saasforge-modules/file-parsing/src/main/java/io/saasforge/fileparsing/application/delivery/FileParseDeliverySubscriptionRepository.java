package io.saasforge.fileparsing.application.delivery;

import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface FileParseDeliverySubscriptionRepository extends FileParseDeliverySubscriptionRegistry {
    record Page(List<FileParseDeliverySubscription> items, long total) { }

    Page page(Long appId, Long tenantId, long offset, int limit);
    Optional<FileParseDeliverySubscription> lock(Long appId, Long tenantId, Long id);
    boolean insert(FileParseDeliverySubscription row, MetadataMaintenanceActor actor, Instant at);
    boolean replace(FileParseDeliverySubscription row, long expectedVersion, MetadataMaintenanceActor actor, Instant at);
    boolean changeBinding(FileParseDeliverySubscription row, Long expected, Long next);
}
