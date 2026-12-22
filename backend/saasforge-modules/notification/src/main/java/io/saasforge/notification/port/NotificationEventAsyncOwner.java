package io.saasforge.notification.port;

/** Declares events whose notification delivery is owned by a durable asynchronous route. */
@FunctionalInterface
public interface NotificationEventAsyncOwner {
    boolean owns(String eventType, int schemaVersion);
}
