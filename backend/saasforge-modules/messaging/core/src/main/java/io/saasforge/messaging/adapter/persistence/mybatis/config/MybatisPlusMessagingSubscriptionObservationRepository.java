package io.saasforge.messaging.adapter.persistence.mybatis.config;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingSubscriptionObservationRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
public final class MybatisPlusMessagingSubscriptionObservationRepository implements MessagingSubscriptionObservationRepository {
    private final MessagingSubscriptionObservationMapper mapper;
    private final MessagingSubscriptionRepository subscriptions;
    public MybatisPlusMessagingSubscriptionObservationRepository(MessagingSubscriptionObservationMapper mapper,MessagingSubscriptionRepository subscriptions) { this.mapper=mapper;this.subscriptions=subscriptions; }
    @Override public void upsert(MessagingSubscriptionObservation value) {
        subscriptions.find(value.owner(),value.subscriptionId()).orElseThrow(MessagingConfigurationErrors::notFound);
        subscriptions.findRevision(value.owner(),value.subscriptionRevisionId()).filter(revision -> revision.subscriptionId().equals(value.subscriptionId())).orElseThrow(MessagingConfigurationErrors::notFound);
        var row=new MessagingSubscriptionObservationEntity();row.setId(value.id());row.setScope(value.owner().scope().name());row.setAppId(value.owner().appId());
        row.setSubscriptionId(value.subscriptionId());row.setSubscriptionRevisionId(value.subscriptionRevisionId());row.setExecutionScope("PLATFORM");row.setTenantId(value.node().tenantId());row.setSourceAppId(null);
        row.setNodeRef(value.node().nodeRef());row.setBootRef(value.node().bootRef());row.setWorkerGroup(value.node().workerGroup());row.setState(value.state().name());row.setErrorCode(value.errorCode());row.setHeartbeatAt(value.heartbeatAt());row.setObservedAt(value.observedAt());
        if (mapper.upsert(row)!=1) throw MessagingConfigurationErrors.conflict();
    }
}
