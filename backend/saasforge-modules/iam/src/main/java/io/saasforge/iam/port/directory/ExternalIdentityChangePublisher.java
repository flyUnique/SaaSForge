package io.saasforge.iam.port.directory;

import io.saasforge.event.model.EventContext;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;

public interface ExternalIdentityChangePublisher {
    void publish(ExternalIdentityStateChanged event, EventContext context);
}
