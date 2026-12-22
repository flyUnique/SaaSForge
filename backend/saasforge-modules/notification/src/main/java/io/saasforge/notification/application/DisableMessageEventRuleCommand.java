package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;

public record DisableMessageEventRuleCommand(SecurityContext context,
        MetadataScope ownerScope, Long ruleId) {
    public DisableMessageEventRuleCommand { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }

}
