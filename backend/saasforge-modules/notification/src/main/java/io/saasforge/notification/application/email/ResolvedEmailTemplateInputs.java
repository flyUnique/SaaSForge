package io.saasforge.notification.application.email;

public record ResolvedEmailTemplateInputs(
        String subject,
        String body,
        Long channelAccountId,
        String channelPayloadSnapshot
) {
}
