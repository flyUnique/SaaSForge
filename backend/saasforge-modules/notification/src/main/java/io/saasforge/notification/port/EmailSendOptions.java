package io.saasforge.notification.port;

import io.saasforge.notification.application.email.EmailContentType;

import java.util.List;

public record EmailSendOptions(
        EmailContentType contentType,
        List<EmailSendInlineImage> inlineImages,
        List<EmailSendAttachment> attachments
) {

    public EmailSendOptions {
        inlineImages = inlineImages == null ? List.of() : List.copyOf(inlineImages);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public EmailSendOptions(EmailContentType contentType, List<EmailSendAttachment> attachments) {
        this(contentType, List.of(), attachments);
    }

    public static EmailSendOptions empty() {
        return new EmailSendOptions(null, List.of(), List.of());
    }
}
