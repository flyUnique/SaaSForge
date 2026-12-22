package io.saasforge.notification.application.email;

public record EmailChannelSettings(
        Long accountId,
        String providerCode,
        String senderName,
        String senderAddress,
        EmailDefaultSignature defaultSignature
) {

    public EmailChannelSettings {
        defaultSignature = defaultSignature == null ? EmailDefaultSignature.empty() : defaultSignature;
    }
}
