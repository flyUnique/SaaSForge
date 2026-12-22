package io.saasforge.notification.port;

import java.util.List;

public interface NotificationAudienceResolverPort {

    List<NotificationAudienceResolvedUser> resolve(NotificationAudienceResolveCommand command);

    default List<NotificationAudienceResolvedUser> estimate(NotificationAudienceResolveCommand command) {
        return resolve(command);
    }
}
