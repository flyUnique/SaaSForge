package io.saasforge.notification.application.email;

public record EmailAttachmentBindingRule(
        String bizTypeField,
        String bizIdField,
        String bizRole
) {
}
