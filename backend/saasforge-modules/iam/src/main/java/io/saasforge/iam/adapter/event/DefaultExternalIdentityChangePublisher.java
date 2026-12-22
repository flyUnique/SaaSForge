package io.saasforge.iam.adapter.event;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;
import io.saasforge.iam.port.directory.ExternalIdentityChangePublisher;

import java.util.Objects;

public final class DefaultExternalIdentityChangePublisher implements ExternalIdentityChangePublisher {
    private final EventPublisher publisher;
    public DefaultExternalIdentityChangePublisher(EventPublisher publisher) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
    }
    public void publish(ExternalIdentityStateChanged event, EventContext context) {
        publisher.publish(event, context);
    }
}
