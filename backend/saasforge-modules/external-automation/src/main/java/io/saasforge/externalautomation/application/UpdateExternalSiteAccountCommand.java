package io.saasforge.externalautomation.application;

import io.saasforge.security.SecurityContext;

import java.util.Map;
import java.util.Objects;

public record UpdateExternalSiteAccountCommand(
        SecurityContext context,
        Long accountId,
        String accountAlias,
        Map<String, Object> siteProfile
) {
    public UpdateExternalSiteAccountCommand {
        context = Objects.requireNonNull(context, "context must not be null");
        accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        if (accountAlias == null || accountAlias.isBlank()) {
            throw new IllegalArgumentException("accountAlias must not be blank");
        }
        siteProfile = JsonPayloadMaps.copyObject(siteProfile, "siteProfile");
    }
}
