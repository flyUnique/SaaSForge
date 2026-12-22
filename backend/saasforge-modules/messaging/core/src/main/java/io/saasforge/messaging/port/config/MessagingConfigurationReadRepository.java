package io.saasforge.messaging.port.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingReferenceSummary;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import java.util.Optional;

public interface MessagingConfigurationReadRepository {
    MessagingPage<MessagingConfigurationAction> actions(MetadataOwner owner,MessagingResourceKind kind,Long id,int pageNo,int pageSize);
    MessagingPage<MessagingSubscriptionObservation> observations(MetadataOwner owner,Long subscriptionId,int pageNo,int pageSize);
    boolean draining(MetadataOwner owner,Long subscriptionId);
    Optional<MessagingReferenceSummary> references(MetadataOwner owner,MessagingResourceKind kind,Long id);
}
