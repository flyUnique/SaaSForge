package io.saasforge.reporting.adapter.notification;

import io.saasforge.event.model.EventContext;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.reporting.application.port.ReportNotificationPort;
import io.saasforge.reporting.application.port.ReportingNotificationEvent;

import java.util.Objects;

public final class EventPublisherReportNotificationAdapter implements ReportNotificationPort {

    private final EventPublisher eventPublisher;

    public EventPublisherReportNotificationAdapter(EventPublisher eventPublisher) {
        this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
    }

    @Override
    public void publish(EventContext context, ReportingNotificationEvent event) {
        eventPublisher.publish(Objects.requireNonNull(event, "event"),
                context == null ? EventContext.empty() : context);
    }
}
