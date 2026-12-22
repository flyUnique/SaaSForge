package io.saasforge.notification.port;

import io.saasforge.security.SecurityContext;

import java.util.List;

public record NotificationAudienceResolveCommand(
        SecurityContext context,
        String audienceMode,
        List<Long> userIds,
        List<Long> roleIds,
        List<Long> orgIds,
        boolean includeChildOrgs,
        boolean onlyActiveUsers
) {
    public NotificationAudienceResolveCommand {
        userIds = userIds == null ? List.of() : List.copyOf(userIds);
        roleIds = roleIds == null ? List.of() : List.copyOf(roleIds);
        orgIds = orgIds == null ? List.of() : List.copyOf(orgIds);
    }
}
