package io.saasforge.notification.port;

import java.util.Objects;

public record NotificationAudienceResolvedUser(
        Long userId,
        String displayName,
        String username,
        String primaryOrgName,
        String status
) {
    public NotificationAudienceResolvedUser {
        Objects.requireNonNull(userId, "userId must not be null");
    }
}
