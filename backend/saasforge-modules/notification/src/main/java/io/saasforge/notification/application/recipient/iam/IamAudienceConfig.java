package io.saasforge.notification.application.recipient.iam;

import java.util.List;

public record IamAudienceConfig(
        IamAudienceMode audienceMode,
        List<Long> userIds,
        List<Long> roleIds,
        List<Long> orgIds,
        boolean includeChildOrgs,
        boolean onlyActiveUsers
) {
    public IamAudienceConfig {
        userIds = userIds == null ? List.of() : List.copyOf(userIds);
        roleIds = roleIds == null ? List.of() : List.copyOf(roleIds);
        orgIds = orgIds == null ? List.of() : List.copyOf(orgIds);
    }
}
