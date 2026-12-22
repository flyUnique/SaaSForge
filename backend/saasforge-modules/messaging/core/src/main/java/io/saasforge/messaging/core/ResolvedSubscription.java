package io.saasforge.messaging.core;

import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import java.util.Objects;

public record ResolvedSubscription(MessagingSubscription root,MessagingSubscriptionRevision revision,ResolvedMessageTarget target,boolean draining) {
    public ResolvedSubscription(MessagingSubscription root,MessagingSubscriptionRevision revision,ResolvedMessageTarget target) {
        this(root,revision,target,false);
    }
    public ResolvedSubscription {
        Objects.requireNonNull(root);Objects.requireNonNull(revision);Objects.requireNonNull(target);
        if (root.status()!=MessagingConfigurationStatus.ACTIVE || !revision.id().equals(root.activeRevisionId())
                || !root.id().equals(revision.subscriptionId()) || !root.owner().equals(revision.owner())
                || !root.owner().equals(target.reference().bindingOwner())
                || !revision.binding().revisionId().equals(target.reference().bindingRevisionId())
                || !revision.connectionId().equals(target.reference().connectionId()) || !root.workerGroup().equals(revision.workerGroup())) {
            throw new IllegalArgumentException("subscription must resolve its exact active revision and target");
        }
    }
    public MessageReceiveContext receiveContext() {
        return new MessageReceiveContext(target.reference().connectionId(),target.reference().connectionRevisionId(),root.id(),revision.id(),root.owner(),revision.settings().consumerCode(),target.channel());
    }
}
