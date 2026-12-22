package io.saasforge.notification.application.email;

import java.util.List;

public record EmailChannelPayloadSnapshot(
        int version,
        EmailContentType contentType,
        EmailSignatureMode signatureMode,
        Long channelAccountId,
        List<EmailInlineImageSnapshot> inlineImages,
        List<EmailAttachmentSnapshot> attachments
) {

    public EmailChannelPayloadSnapshot {
        signatureMode = signatureMode == null ? EmailSignatureMode.NONE : signatureMode;
        inlineImages = inlineImages == null ? List.of() : List.copyOf(inlineImages);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public EmailChannelPayloadSnapshot(
            int version,
            EmailContentType contentType,
            EmailSignatureMode signatureMode,
            Long channelAccountId,
            List<EmailAttachmentSnapshot> attachments
    ) {
        this(version, contentType, signatureMode, channelAccountId, List.of(), attachments);
    }

    public static EmailChannelPayloadSnapshot empty() {
        return new EmailChannelPayloadSnapshot(1, null, EmailSignatureMode.NONE, null, List.of(), List.of());
    }
}
