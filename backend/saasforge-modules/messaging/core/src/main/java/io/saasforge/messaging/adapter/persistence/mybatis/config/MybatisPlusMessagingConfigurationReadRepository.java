package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingReferenceSummary;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingConfigurationReadRepository;
import java.util.Optional;

public final class MybatisPlusMessagingConfigurationReadRepository implements MessagingConfigurationReadRepository {
    private final MessagingConfigurationStore<MessagingConfigurationActionEntity,MessagingConfigurationAction> actions;
    private final MessagingConfigurationStore<MessagingSubscriptionObservationEntity,MessagingSubscriptionObservation> observations;
    private final MessagingConfigurationReferenceMapper references;
    public MybatisPlusMessagingConfigurationReadRepository(MessagingConfigurationActionMapper actions,MessagingSubscriptionObservationMapper observations,MessagingConfigurationReferenceMapper references) {
        this.actions=new MessagingConfigurationStore<>(actions,MessagingConfigurationCodec::domain);
        this.observations=new MessagingConfigurationStore<>(observations,MessagingConfigurationCodec::domain);
        this.references=references;
    }
    @Override public MessagingPage<MessagingConfigurationAction> actions(MetadataOwner owner,MessagingResourceKind kind,Long id,int pageNo,int pageSize) {
        return actions.page(MessagingConfigurationStore.<MessagingConfigurationActionEntity>owned(owner).eq("resource_kind",java.util.Objects.requireNonNull(kind).name())
                .eq("resource_id",MessagingConfigValues.id(id)),pageNo,pageSize,"occurred_at","id");
    }
    @Override public MessagingPage<MessagingSubscriptionObservation> observations(MetadataOwner owner,Long id,int pageNo,int pageSize) {
        return observations.page(MessagingConfigurationStore.<MessagingSubscriptionObservationEntity>owned(owner).eq("subscription_id",MessagingConfigValues.id(id)),pageNo,pageSize,"heartbeat_at","id");
    }
    @Override public boolean draining(MetadataOwner owner,Long id) {
        MessagingConfigValues.owner(owner);MessagingConfigValues.id(id);
        return references.draining(owner.scope().name(),owner.appId(),id);
    }
    @Override public Optional<MessagingReferenceSummary> references(MetadataOwner owner,MessagingResourceKind kind,Long id) {
        MessagingConfigValues.owner(owner);MessagingConfigValues.id(id);
        return Optional.ofNullable(switch(java.util.Objects.requireNonNull(kind)) {
            case CONNECTION -> references.connection(owner.scope().name(),owner.appId(),id);
            case BINDING -> references.binding(owner.scope().name(),owner.appId(),id);
            case SUBSCRIPTION -> throw new IllegalArgumentException("subscription references are read through observations");
        });
    }
}
