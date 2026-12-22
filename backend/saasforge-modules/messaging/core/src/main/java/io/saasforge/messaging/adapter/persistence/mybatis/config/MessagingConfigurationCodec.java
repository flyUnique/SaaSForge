package io.saasforge.messaging.adapter.persistence.mybatis.config;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerDestinationSettings;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.security.crypto.EncryptedCredential;
import tools.jackson.databind.json.JsonMapper;

final class MessagingConfigurationCodec {
    private static final JsonMapper JSON = new JsonMapper();
    private MessagingConfigurationCodec() { }
    private static String encode(Object value) { return JSON.writeValueAsString(value); }
    private static <T> T decode(String body, Class<T> type) {
        try { return JSON.readValue(body,type); }
        catch (RuntimeException invalid) { throw new IllegalStateException("invalid persisted messaging configuration"); }
    }
    private static MetadataOwner owner(MessagingOwnedEntity value) {
        return new MetadataOwner(MetadataScope.valueOf(value.getScope()),value.getAppId(),null);
    }
    private static void owned(MessagingOwnedEntity row, Long id, MetadataOwner owner) {
        row.setId(id); row.setScope(owner.scope().name()); row.setAppId(owner.appId());
    }
    static MessagingConnectionEntity entity(MessagingConnection v) {
        var row = new MessagingConnectionEntity(); owned(row,v.id(),v.owner());
        row.setCode(v.code());
        row.setName(v.name());
        row.setActiveRevisionId(v.activeRevisionId());
        row.setLatestRevisionNo(v.latestRevisionNo());
        row.setVersionNo(v.versionNo());
        row.setCreatedBy(v.createdBy());
        row.setCreatedAt(v.createdAt());
        row.setUpdatedBy(v.updatedBy());
        row.setUpdatedAt(v.updatedAt());
        row.setStatus(v.status().name());
        row.setBrokerType(v.brokerType().name());
        return row;
    }
    static MessagingConnection domain(MessagingConnectionEntity row) {
        return new MessagingConnection(row.getId(),owner(row),row.getCode(),row.getName(),MessageBrokerType.valueOf(row.getBrokerType()),MessagingConfigurationStatus.valueOf(row.getStatus()),row.getActiveRevisionId(),row.getLatestRevisionNo(),row.getVersionNo(),row.getCreatedBy(),row.getCreatedAt(),row.getUpdatedBy(),row.getUpdatedAt());
    }
    static MessagingBindingEntity entity(MessagingBinding v) {
        var row = new MessagingBindingEntity(); owned(row,v.id(),v.owner());
        row.setCode(v.code());
        row.setName(v.name());
        row.setActiveRevisionId(v.activeRevisionId());
        row.setLatestRevisionNo(v.latestRevisionNo());
        row.setVersionNo(v.versionNo());
        row.setCreatedBy(v.createdBy());
        row.setCreatedAt(v.createdAt());
        row.setUpdatedBy(v.updatedBy());
        row.setUpdatedAt(v.updatedAt());
        row.setStatus(v.status().name());
        row.setChannelCode(v.channelCode());
        row.setDefaultTarget(v.defaultTarget());
        return row;
    }
    static MessagingBinding domain(MessagingBindingEntity row) {
        return new MessagingBinding(row.getId(),owner(row),row.getCode(),row.getName(),row.getChannelCode(),row.getDefaultTarget(),MessagingConfigurationStatus.valueOf(row.getStatus()),row.getActiveRevisionId(),row.getLatestRevisionNo(),row.getVersionNo(),row.getCreatedBy(),row.getCreatedAt(),row.getUpdatedBy(),row.getUpdatedAt());
    }
    static MessagingSubscriptionEntity entity(MessagingSubscription v) {
        var row = new MessagingSubscriptionEntity(); owned(row,v.id(),v.owner());
        row.setCode(v.code());
        row.setName(v.name());
        row.setActiveRevisionId(v.activeRevisionId());
        row.setLatestRevisionNo(v.latestRevisionNo());
        row.setVersionNo(v.versionNo());
        row.setCreatedBy(v.createdBy());
        row.setCreatedAt(v.createdAt());
        row.setUpdatedBy(v.updatedBy());
        row.setUpdatedAt(v.updatedAt());
        row.setStatus(v.status().name());
        row.setWorkerGroup(v.workerGroup());
        return row;
    }
    static MessagingSubscription domain(MessagingSubscriptionEntity row) {
        return new MessagingSubscription(row.getId(),owner(row),row.getCode(),row.getName(),row.getWorkerGroup(),MessagingConfigurationStatus.valueOf(row.getStatus()),row.getActiveRevisionId(),row.getLatestRevisionNo(),row.getVersionNo(),row.getCreatedBy(),row.getCreatedAt(),row.getUpdatedBy(),row.getUpdatedAt());
    }
    static MessagingConnectionRevisionEntity entity(MessagingConnectionRevision v) {
        var row = new MessagingConnectionRevisionEntity(); owned(row,v.id(),v.owner());
        row.setConnectionId(v.connectionId());
        row.setRevisionNo(v.revisionNo());
        row.setChangedBy(v.changedBy());
        row.setCreatedAt(v.createdAt());
        row.setSettingsPayload(encode(v.settings()));
        if (v.credential()!=null) {
            row.setCredentialCiphertext(v.credential().ciphertext()); row.setCredentialNonce(v.credential().nonce()); row.setCredentialKeyVersion(v.credential().keyVersion());
        }
        return row;
    }
    static MessagingConnectionRevision domain(MessagingConnectionRevisionEntity row) {
        return new MessagingConnectionRevision(row.getId(),owner(row),row.getConnectionId(),row.getRevisionNo(),decode(row.getSettingsPayload(),BrokerConnectionSettings.class),row.getCredentialCiphertext()==null?null:new EncryptedCredential(row.getCredentialCiphertext(),row.getCredentialNonce(),row.getCredentialKeyVersion()),row.getChangedBy(),row.getCreatedAt());
    }
    static MessagingBindingRevisionEntity entity(MessagingBindingRevision v) {
        var row = new MessagingBindingRevisionEntity(); owned(row,v.id(),v.owner());
        row.setBindingId(v.bindingId());
        row.setRevisionNo(v.revisionNo());
        row.setChangedBy(v.changedBy());
        row.setCreatedAt(v.createdAt());
        row.setConnectionScope(v.connection().owner().scope().name()); row.setConnectionAppId(v.connection().owner().appId());
        row.setConnectionId(v.connectionId()); row.setConnectionRevisionId(v.connection().revisionId());
        row.setBrokerType(v.brokerType().name()); row.setDestinationPayload(encode(v.destination())); row.setPublishMode(v.publishMode().name());
        return row;
    }
    static MessagingBindingRevision domain(MessagingBindingRevisionEntity row) {
        return new MessagingBindingRevision(row.getId(),owner(row),row.getBindingId(),row.getRevisionNo(),new ConnectionRevisionReference(new MetadataOwner(MetadataScope.valueOf(row.getConnectionScope()),row.getConnectionAppId(),null),row.getConnectionRevisionId()),row.getConnectionId(),MessageBrokerType.valueOf(row.getBrokerType()),decode(row.getDestinationPayload(),BrokerDestinationSettings.class),MessagePublishMode.valueOf(row.getPublishMode()),row.getChangedBy(),row.getCreatedAt());
    }
    static MessagingSubscriptionRevisionEntity entity(MessagingSubscriptionRevision v) {
        var row = new MessagingSubscriptionRevisionEntity(); owned(row,v.id(),v.owner());
        row.setSubscriptionId(v.subscriptionId());
        row.setRevisionNo(v.revisionNo());
        row.setChangedBy(v.changedBy());
        row.setCreatedAt(v.createdAt());
        row.setBindingRevisionId(v.binding().revisionId()); row.setConnectionId(v.connectionId()); row.setWorkerGroup(v.workerGroup());
        row.setSettingsPayload(encode(v.settings())); row.setPhysicalGroup(v.physicalGroup()); row.setPhysicalQueue(v.physicalQueue());
        return row;
    }
    static MessagingSubscriptionRevision domain(MessagingSubscriptionRevisionEntity row) {
        return new MessagingSubscriptionRevision(row.getId(),owner(row),row.getSubscriptionId(),row.getRevisionNo(),new BindingRevisionReference(owner(row),row.getBindingRevisionId()),row.getConnectionId(),row.getWorkerGroup(),decode(row.getSettingsPayload(),SubscriptionSettings.class),row.getPhysicalGroup(),row.getPhysicalQueue(),row.getChangedBy(),row.getCreatedAt());
    }
    static MessagingConfigurationActionEntity entity(MessagingConfigurationAction v) {
        var row = new MessagingConfigurationActionEntity(); owned(row,v.id(),v.owner());
        row.setResourceKind(v.resourceKind().name()); row.setResourceId(v.resourceId()); row.setAction(v.action().name());
        row.setBeforeRevisionId(v.beforeRevisionId()); row.setAfterRevisionId(v.afterRevisionId()); row.setActorId(v.actorId());
        row.setOperationAppId(v.operationAppId()); row.setOperationTenantId(v.operationTenantId()); row.setOccurredAt(v.occurredAt());
        return row;
    }
    static MessagingConfigurationAction domain(MessagingConfigurationActionEntity row) {
        return new MessagingConfigurationAction(row.getId(),owner(row),io.saasforge.messaging.core.config.MessagingResourceKind.valueOf(row.getResourceKind()),row.getResourceId(),
                io.saasforge.messaging.core.config.MessagingConfigurationActionType.valueOf(row.getAction()),row.getBeforeRevisionId(),row.getAfterRevisionId(),row.getActorId(),row.getOperationAppId(),row.getOperationTenantId(),row.getOccurredAt());
    }
    static io.saasforge.messaging.core.MessagingSubscriptionObservation domain(MessagingSubscriptionObservationEntity row) {
        return new io.saasforge.messaging.core.MessagingSubscriptionObservation(row.getId(),owner(row),row.getSubscriptionId(),row.getSubscriptionRevisionId(),
                new io.saasforge.messaging.core.MessagingNodeIdentity(row.getTenantId(),row.getNodeRef(),row.getBootRef(),row.getWorkerGroup()),
                io.saasforge.messaging.core.SubscriptionNodeState.valueOf(row.getState()),row.getErrorCode(),row.getHeartbeatAt(),row.getObservedAt());
    }
}
