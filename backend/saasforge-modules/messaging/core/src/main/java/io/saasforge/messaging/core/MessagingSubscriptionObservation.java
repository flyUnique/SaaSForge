package io.saasforge.messaging.core;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
public record MessagingSubscriptionObservation(Long id,MetadataOwner owner,Long subscriptionId,Long subscriptionRevisionId,
        MessagingNodeIdentity node,SubscriptionNodeState state,String errorCode,Instant heartbeatAt,Instant observedAt) {
    public MessagingSubscriptionObservation {
        id=MessagingConfigValues.id(id);owner=MessagingConfigValues.owner(owner);subscriptionId=MessagingConfigValues.id(subscriptionId);
        subscriptionRevisionId=MessagingConfigValues.id(subscriptionRevisionId);Objects.requireNonNull(node);Objects.requireNonNull(state);
        if (errorCode!=null) errorCode=MessagingConfigValues.text(errorCode,100,"observation error code");
        Objects.requireNonNull(heartbeatAt);Objects.requireNonNull(observedAt);
    }
    public String effectiveStatus(Instant now,Duration heartbeatTimeout) {
        if (heartbeatTimeout==null || heartbeatTimeout.isNegative() || heartbeatTimeout.isZero()) throw new IllegalArgumentException("positive heartbeat timeout required");
        return heartbeatAt.isBefore(now.minus(heartbeatTimeout))?"STALE":state.name();
    }
}
