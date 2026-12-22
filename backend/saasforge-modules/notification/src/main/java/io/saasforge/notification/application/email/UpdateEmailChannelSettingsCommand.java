package io.saasforge.notification.application.email;

import io.saasforge.security.SecurityContext;

public record UpdateEmailChannelSettingsCommand(
        SecurityContext context,
        String providerCode,
        String senderName,
        String senderAddress,
        EmailDefaultSignature defaultSignature
) {
}
