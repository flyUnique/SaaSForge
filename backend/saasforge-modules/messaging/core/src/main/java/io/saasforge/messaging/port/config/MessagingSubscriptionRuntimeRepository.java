package io.saasforge.messaging.port.config;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.config.MessagingSubscription;
import java.util.List;
import java.util.Optional;
public interface MessagingSubscriptionRuntimeRepository {
    List<MessagingSubscription> assigned(MessagingNodeIdentity node,Long afterId,int limit);
    Optional<MessagingSubscription> current(MessagingNodeIdentity node,MetadataOwner owner,Long subscriptionId);
}
