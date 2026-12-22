package io.saasforge.notification.domain;

import java.util.List;
import java.util.Objects;

/** Complete authored content without persistence, lifecycle, owner or invented native IDs. */
public record MessageTemplateDefinition(String templateCode, String templateName, List<MessageChannel> channels,
        MessageType messageType, MessageContentFormat contentFormat, String languageTag, String subjectTemplate,
        String bodyTemplate, String providerTemplateId, String variablesSchema, String configPayload) {
    public MessageTemplateDefinition {
        text(templateCode, 100, "templateCode"); text(templateName, 100, "templateName"); text(languageTag, 20, "languageTag");
        text(bodyTemplate, 1_000_000, "bodyTemplate"); text(variablesSchema, 262144, "variablesSchema"); text(configPayload, 262144, "configPayload");
        Objects.requireNonNull(messageType); Objects.requireNonNull(contentFormat);
        channels = List.copyOf(channels);
        if (channels.isEmpty() || channels.stream().distinct().count() != channels.size()
                || !MessageContentFormatPolicy.unsupportedChannels(channels, contentFormat).isEmpty())
            throw new IllegalArgumentException("Invalid template channels/content format");
        if (providerTemplateId != null && (providerTemplateId.isBlank() || providerTemplateId.length() > 128))
            throw new IllegalArgumentException("Invalid provider template id");
    }
    public static MessageTemplateDefinition of(MessageTemplate value) {
        return new MessageTemplateDefinition(value.templateCode(), value.templateName(), value.channels(), value.messageType(), value.contentFormat(),
                value.languageTag(), value.subjectTemplate(), value.bodyTemplate(), value.providerTemplateId(), value.variablesSchema(), value.configPayload());
    }
    private static void text(String value, int max, String field) {
        if (value == null || value.isBlank() || value.length() > max) throw new IllegalArgumentException("Invalid template " + field);
    }
}
