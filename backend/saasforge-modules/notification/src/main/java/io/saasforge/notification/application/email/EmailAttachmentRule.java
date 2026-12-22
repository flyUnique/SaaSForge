package io.saasforge.notification.application.email;

public record EmailAttachmentRule(
        EmailAttachmentSource source,
        String fileCode,
        String variableName,
        String displayName,
        boolean required,
        EmailAttachmentBindingRule binding
) {
}
