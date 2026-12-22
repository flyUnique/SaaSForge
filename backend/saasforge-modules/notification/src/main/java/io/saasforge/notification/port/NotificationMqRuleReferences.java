package io.saasforge.notification.port;

/** Only current enabled publication projections retain the logical target for future events. */
@FunctionalInterface
public interface NotificationMqRuleReferences {
    boolean hasPublishedReference(Long appId, String code);
}
