package io.saasforge.notification.application;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageContentFormat;
import io.saasforge.notification.domain.MessageType;
import io.saasforge.security.SecurityContext;

import java.util.List;

public record UpdateMessageTemplateCommand(
        SecurityContext context,
        MetadataScope ownerScope,
        Long templateId,
        String templateCode,
        String templateName,
        List<MessageChannel> channels,
        MessageType messageType,
        MessageContentFormat contentFormat,
        String languageTag,
        Integer version,
        String subjectTemplate,
        String bodyTemplate,
        String providerTemplateId,
        String variablesSchema,
        String configPayload
) {

    public UpdateMessageTemplateCommand {
        java.util.Objects.requireNonNull(ownerScope, "ownerScope");
        if (contentFormat == null) {
            throw new IllegalArgumentException("contentFormat must not be null");
        }
    }

    public UpdateMessageTemplateCommand(
            SecurityContext context,
            MetadataScope ownerScope,
            Long templateId,
            String templateCode,
            String templateName,
            List<MessageChannel> channels,
            MessageType messageType,
            String languageTag,
            Integer version,
            String subjectTemplate,
            String bodyTemplate,
            String providerTemplateId,
            String variablesSchema,
            String configPayload
    ) {
        this(
                context, ownerScope, templateId, templateCode, templateName, channels, messageType,
                MessageContentFormat.PLAIN_TEXT, languageTag, version, subjectTemplate,
                bodyTemplate, providerTemplateId, variablesSchema, configPayload
        );
    }

    public UpdateMessageTemplateCommand(
            SecurityContext context,
            MetadataScope ownerScope,
            Long templateId,
            String templateCode,
            String templateName,
            MessageChannel channel,
            MessageType messageType,
            MessageContentFormat contentFormat,
            String languageTag,
            Integer version,
            String subjectTemplate,
            String bodyTemplate,
            String providerTemplateId,
            String variablesSchema,
            String configPayload
    ) {
        this(
                context, ownerScope, templateId, templateCode, templateName, List.of(channel), messageType,
                contentFormat, languageTag, version, subjectTemplate, bodyTemplate,
                providerTemplateId, variablesSchema, configPayload
        );
    }

    public UpdateMessageTemplateCommand(
            SecurityContext context,
            MetadataScope ownerScope,
            Long templateId,
            String templateCode,
            String templateName,
            MessageChannel channel,
            MessageType messageType,
            String languageTag,
            Integer version,
            String subjectTemplate,
            String bodyTemplate,
            String providerTemplateId,
            String variablesSchema,
            String configPayload
    ) {
        this(
                context, ownerScope,
                templateId,
                templateCode,
                templateName,
                List.of(channel),
                messageType,
                MessageContentFormat.PLAIN_TEXT,
                languageTag,
                version,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload
        );
    }
}
