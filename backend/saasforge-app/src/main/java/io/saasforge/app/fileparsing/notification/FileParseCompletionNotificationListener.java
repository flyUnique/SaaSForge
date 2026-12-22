package io.saasforge.app.fileparsing.notification;

import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.notification.adapter.messaging.NotificationEventListener;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.security.AppContextResolver;

import java.util.Objects;
import java.util.function.Supplier;

/** Exact completion route; the notification application service retains rule and idempotency ownership. */
public final class FileParseCompletionNotificationListener implements DomainEventListener {
    private final FileParseCompletionFact.Kind kind;
    private final Supplier<NotificationApplicationService> notifications;
    private final EventCatalog catalog;
    private final AppContextResolver apps;

    public FileParseCompletionNotificationListener(FileParseCompletionFact.Kind kind,
            Supplier<NotificationApplicationService> notifications, EventCatalog catalog, AppContextResolver apps) {
        this.kind = Objects.requireNonNull(kind);
        this.notifications = Objects.requireNonNull(notifications);
        this.catalog = Objects.requireNonNull(catalog);
        this.apps = Objects.requireNonNull(apps);
    }
    @Override public String listenerName() { return "file-parsing.notification." + kind.name().toLowerCase(java.util.Locale.ROOT); }
    @Override public String eventType() { return kind.eventType(); }
    @Override public EventDispatchMode dispatchMode() { return EventDispatchMode.MQ_ASYNC; }
    @Override public void onEvent(EventEnvelope envelope) {
        if (!eventType().equals(envelope.eventType()) || envelope.schemaVersion() != 1) {
            throw new IllegalArgumentException("completion notification event does not match its route");
        }
        // The ordinary three-argument route intentionally has no async owners: this is the owner.
        new NotificationEventListener(notifications.get(), catalog, apps).onEvent(envelope);
    }
}
