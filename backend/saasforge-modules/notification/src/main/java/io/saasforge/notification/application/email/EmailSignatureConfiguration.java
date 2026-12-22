package io.saasforge.notification.application.email;

public record EmailSignatureConfiguration(
        EmailSignatureMode mode,
        String contentTemplate,
        java.util.List<EmailInlineImageRule> inlineImages
) {

    public EmailSignatureConfiguration {
        mode = mode == null ? EmailSignatureMode.NONE : mode;
        inlineImages = inlineImages == null ? java.util.List.of() : java.util.List.copyOf(inlineImages);
    }

    public EmailSignatureConfiguration(EmailSignatureMode mode, String contentTemplate) {
        this(mode, contentTemplate, java.util.List.of());
    }

    public static EmailSignatureConfiguration none() {
        return new EmailSignatureConfiguration(EmailSignatureMode.NONE, null, java.util.List.of());
    }
}
