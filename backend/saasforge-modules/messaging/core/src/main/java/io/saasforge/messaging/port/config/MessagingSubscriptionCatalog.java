package io.saasforge.messaging.port.config;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.MessagingSubscription;
import java.util.List;
import java.util.Optional;
/** Explicit PLATFORM worker query contract; never an App metadata fallback lookup. */
public interface MessagingSubscriptionCatalog {
    List<MessagingSubscription> assigned(MessagingNodeIdentity node,Long afterId,int limit);
    Optional<MessagingSubscription> current(MessagingNodeIdentity node,MetadataOwner owner,Long subscriptionId);
    ResolvedSubscription resolve(MessagingNodeIdentity node,MessagingSubscription root);
}
