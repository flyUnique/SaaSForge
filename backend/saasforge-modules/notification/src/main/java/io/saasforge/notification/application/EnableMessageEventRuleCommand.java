package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;

public record EnableMessageEventRuleCommand(SecurityContext context,
        MetadataScope ownerScope, Long ruleId) {
    public EnableMessageEventRuleCommand { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }

}
