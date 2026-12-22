package io.saasforge.notification.port;

import io.saasforge.notification.application.context.NotificationContextEnrichmentContext;
import io.saasforge.notification.application.context.NotificationContextEnrichmentDefinition;

import java.util.Map;

public interface NotificationContextEnricherPort {

    NotificationContextEnrichmentDefinition definition();

    Map<String, String> enrich(NotificationContextEnrichmentContext context);
}
