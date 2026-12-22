package io.saasforge.notification.application.email;

public record EmailDefaultSignature(
        String textTemplate,
        String htmlTemplate,
        java.util.List<EmailInlineImageRule> inlineImages
) {

    public EmailDefaultSignature {
        inlineImages = inlineImages == null ? java.util.List.of() : java.util.List.copyOf(inlineImages);
    }

    public EmailDefaultSignature(String textTemplate, String htmlTemplate) {
        this(textTemplate, htmlTemplate, java.util.List.of());
    }

    public static EmailDefaultSignature empty() {
        return new EmailDefaultSignature(null, null, java.util.List.of());
    }
}
