package io.saasforge.notification.port;

import io.saasforge.security.SecurityContext;

/** App supplies current permissions, target validation and shared credential binding authorization. */
@FunctionalInterface
public interface NotificationHttpAccountPolicy {
    void validate(SecurityContext context, Long profileId, String callbackPath);

    static NotificationHttpAccountPolicy unavailable() {
        return (context, profileId, path) -> { throw new IllegalStateException("NOTIFICATION_HTTP_AUTHORITY_UNAVAILABLE"); };
    }
}
