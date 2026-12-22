package io.saasforge.metadatarelease.adapter.event;

import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.metadatarelease.core.ReleaseInstallationService;

import java.util.Objects;

public final class MetadataReleaseReadyEventListener implements DomainEventListener {

    public static final String LISTENER_NAME = "metadata-release-ready-outbox";

    @Override
    public String listenerName() {
        return LISTENER_NAME;
    }

    @Override
    public String eventType() {
        return ReleaseInstallationService.READY_EVENT_TYPE;
    }

    @Override
    public EventDispatchMode dispatchMode() {
        return EventDispatchMode.MQ_ASYNC;
    }

    @Override
    public void onEvent(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope");
        if (!eventType().equals(envelope.eventType())) {
            throw new IllegalArgumentException("METADATA_RELEASE_READY_EVENT_TYPE_INVALID");
        }
    }
}
