package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;

public record PublishMessageTemplateCommand(SecurityContext context,
        MetadataScope ownerScope, Long templateId) {
    public PublishMessageTemplateCommand { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }

}
