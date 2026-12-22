package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import java.util.Optional;

public interface MessagingSubscriptionRepository {
    Optional<MessagingSubscription> find(MetadataOwner owner, Long id);
    Optional<MessagingSubscription> lock(MetadataOwner owner, Long id);
    Optional<MessagingSubscription> findByCode(MetadataOwner owner, String code);
    void insert(MessagingSubscription subscription);
    boolean update(MessagingSubscription subscription, long expectedVersion);
    void insertRevision(MessagingSubscriptionRevision revision);
    Optional<MessagingSubscriptionRevision> findRevision(MetadataOwner owner, Long revisionId);
    MessagingPage<MessagingSubscriptionRevision> revisions(MetadataOwner owner, Long subscriptionId, int pageNo, int pageSize);
    MessagingPage<MessagingSubscription> page(MetadataOwner owner, MessagingConfigurationQuery query);
    boolean hasActiveReferences(MetadataOwner owner, Long subscriptionId);
}
