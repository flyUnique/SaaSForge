package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.security.SecurityContext;

public record DeleteMessageTemplateCommand(SecurityContext context,
        MetadataScope ownerScope, Long templateId) {
    public DeleteMessageTemplateCommand { java.util.Objects.requireNonNull(ownerScope, "ownerScope"); }

}
