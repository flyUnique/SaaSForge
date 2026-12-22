package io.saasforge.messaging.adapter.persistence.mybatis.config;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRuntimeRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
public final class MybatisPlusMessagingSubscriptionRuntimeRepository implements MessagingSubscriptionRuntimeRepository {
    private final MessagingSubscriptionMapper mapper;
    private final MessagingSubscriptionRepository subscriptions;
    public MybatisPlusMessagingSubscriptionRuntimeRepository(MessagingSubscriptionMapper mapper,MessagingSubscriptionRepository subscriptions) { this.mapper=mapper;this.subscriptions=subscriptions; }
    @Override public List<MessagingSubscription> assigned(MessagingNodeIdentity node,Long afterId,int limit) {
        Objects.requireNonNull(node,"platform node required");
        if (limit<1 || limit>100 || (afterId!=null && afterId<1)) throw new IllegalArgumentException("invalid subscription scan");
        return mapper.findAssigned(node.workerGroup(),afterId,limit).stream().map(MessagingConfigurationCodec::domain).toList();
    }
    @Override public Optional<MessagingSubscription> current(MessagingNodeIdentity node,MetadataOwner owner,Long id) {
        Objects.requireNonNull(node,"platform node required");
        return subscriptions.find(owner,id).filter(root -> root.status()==MessagingConfigurationStatus.ACTIVE && root.workerGroup().equals(node.workerGroup()));
    }
}
