package io.saasforge.notification.application.email;

import java.util.List;

public record EmailTemplateConfiguration(
        EmailSignatureConfiguration signature,
        List<EmailInlineImageRule> inlineImages,
        List<EmailAttachmentRule> attachments
) {

    public EmailTemplateConfiguration {
        signature = signature == null ? EmailSignatureConfiguration.none() : signature;
        inlineImages = inlineImages == null ? List.of() : List.copyOf(inlineImages);
        attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public static EmailTemplateConfiguration empty() {
        return new EmailTemplateConfiguration(EmailSignatureConfiguration.none(), List.of(), List.of());
    }
}
