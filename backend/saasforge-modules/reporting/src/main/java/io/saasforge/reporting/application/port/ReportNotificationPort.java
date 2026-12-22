package io.saasforge.reporting.application.port;

import io.saasforge.event.model.EventContext;

public interface ReportNotificationPort {

    void publish(EventContext context, ReportingNotificationEvent event);

    static ReportNotificationPort noop() {
        return (context, event) -> { };
    }
}
