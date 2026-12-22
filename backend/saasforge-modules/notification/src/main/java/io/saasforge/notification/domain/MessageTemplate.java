package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record MessageTemplate(
        Long id,
        Long appId,
        Long tenantId,
        String templateCode,
        String templateName,
        List<MessageChannel> channels,
        MessageType messageType,
        MessageContentFormat contentFormat,
        String languageTag,
        Integer version,
        MessageTemplateStatus status,
        String subjectTemplate,
        String bodyTemplate,
        String providerTemplateId,
        String variablesSchema,
        String configPayload,
        Instant publishedAt,
        Long publishedBy,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {

    public MessageTemplate {
        Objects.requireNonNull(id, "id must not be null");
        requirePositive(appId, "appId must be positive");
        requireNullablePositive(tenantId, "tenantId must be positive");
        Objects.requireNonNull(channels, "channels must not be null");
        Objects.requireNonNull(messageType, "messageType must not be null");
        Objects.requireNonNull(contentFormat, "contentFormat must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(templateCode, "templateCode must not be blank");
        requireText(templateName, "templateName must not be blank");
        requireText(languageTag, "languageTag must not be blank");
        requireText(bodyTemplate, "bodyTemplate must not be blank");
        channels = normalizeChannels(channels);
        List<MessageChannel> unsupportedChannels = MessageContentFormatPolicy.unsupportedChannels(
                channels,
                contentFormat
        );
        if (!unsupportedChannels.isEmpty()) {
            throw new IllegalArgumentException(
                    "content format " + contentFormat + " is unsupported by channels " + unsupportedChannels
            );
        }
        if (version == null || version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        variablesSchema = defaultJsonObject(variablesSchema);
        configPayload = defaultJsonObject(configPayload);
        requirePositive(createdBy, "createdBy must be a registered SYS_USER id");
        requirePositive(updatedBy, "updatedBy must be a registered SYS_USER id");
        if ((publishedAt == null) != (publishedBy == null)) {
            throw new IllegalArgumentException("publishedAt and publishedBy must be present together");
        }
        requireNullablePositive(publishedBy, "publishedBy must be a registered SYS_USER id");
        if (status == MessageTemplateStatus.DRAFT && publishedAt != null) {
            throw new IllegalArgumentException("draft template cannot have a publication fact");
        }
        if (status == MessageTemplateStatus.PUBLISHED && publishedAt == null) {
            throw new IllegalArgumentException("published template requires a publication fact");
        }
        if (versionNo == null || versionNo < 0) {
            throw new IllegalArgumentException("versionNo must be explicit and nonnegative");
        }
    }

    public static MessageTemplate installedPublication(Long id, Long appId, Long ownerTenantId, int businessVersion,
            MessageTemplateDefinition content, Long publisher, Instant at) {
        return new MessageTemplate(id, appId, ownerTenantId, content.templateCode(), content.templateName(), content.channels(),
                content.messageType(), content.contentFormat(), content.languageTag(), businessVersion, MessageTemplateStatus.PUBLISHED,
                content.subjectTemplate(), content.bodyTemplate(), content.providerTemplateId(), content.variablesSchema(), content.configPayload(),
                at, publisher, publisher, publisher, at, at, 0L);
    }

    public static MessageTemplate draft(
            Long id,
            Long appId,
            Long tenantId,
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
            String configPayload,
            Long createdBy,
            Instant now
    ) {
        return draft(
                id,
                appId,
                tenantId,
                templateCode,
                templateName,
                List.of(channel),
                messageType,
                contentFormat,
                languageTag,
                version,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload,
                createdBy,
                now
        );
    }

    public static MessageTemplate draft(
            Long id,
            Long appId,
            Long tenantId,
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
            String configPayload,
            Long createdBy,
            Instant now
    ) {
        return draft(
                id, appId, tenantId, templateCode, templateName, channel, messageType,
                MessageContentFormat.PLAIN_TEXT, languageTag, version, subjectTemplate,
                bodyTemplate, providerTemplateId, variablesSchema, configPayload, createdBy, now
        );
    }

    public static MessageTemplate draft(
            Long id,
            Long appId,
            Long tenantId,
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
            String configPayload,
            Long createdBy,
            Instant now
    ) {
        return new MessageTemplate(
                id,
                appId,
                tenantId,
                templateCode,
                templateName,
                channels,
                messageType,
                contentFormat,
                languageTag,
                version,
                MessageTemplateStatus.DRAFT,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload,
                null,
                null,
                createdBy,
                createdBy,
                now,
                now,
                0L
        );
    }

    public static MessageTemplate draft(
            Long id,
            Long appId,
            Long tenantId,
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
            String configPayload,
            Long createdBy,
            Instant now
    ) {
        return draft(
                id, appId, tenantId, templateCode, templateName, channels, messageType,
                MessageContentFormat.PLAIN_TEXT, languageTag, version, subjectTemplate,
                bodyTemplate, providerTemplateId, variablesSchema, configPayload, createdBy, now
        );
    }

    public MessageTemplate publish(Long actorId, Instant now) {
        if (status != MessageTemplateStatus.DRAFT) {
            throw new IllegalStateException("only draft template can be published");
        }
        return new MessageTemplate(
                id,
                appId,
                tenantId,
                templateCode,
                templateName,
                channels,
                messageType,
                contentFormat,
                languageTag,
                version,
                MessageTemplateStatus.PUBLISHED,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload,
                now,
                actorId,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public MessageTemplate updateDraft(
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
            String configPayload,
            Long actorId,
            Instant now
    ) {
        if (status != MessageTemplateStatus.DRAFT) {
            throw new IllegalStateException("only draft template can be updated");
        }
        if (!this.templateCode.equals(templateCode) || !this.version.equals(version)) {
            throw new IllegalArgumentException("Template code and business version are immutable");
        }
        return new MessageTemplate(
                id,
                appId,
                tenantId,
                templateCode,
                templateName,
                channels,
                messageType,
                contentFormat,
                languageTag,
                version,
                MessageTemplateStatus.DRAFT,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload,
                publishedAt,
                publishedBy,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public MessageTemplate updateDraft(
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
            String configPayload,
            Long actorId,
            Instant now
    ) {
        return updateDraft(
                templateCode, templateName, channels, messageType, MessageContentFormat.PLAIN_TEXT,
                languageTag, version, subjectTemplate, bodyTemplate, providerTemplateId,
                variablesSchema, configPayload, actorId, now
        );
    }

    public MessageTemplate archive(Long actorId, Instant now) {
        return new MessageTemplate(
                id,
                appId,
                tenantId,
                templateCode,
                templateName,
                channels,
                messageType,
                contentFormat,
                languageTag,
                version,
                MessageTemplateStatus.ARCHIVED,
                subjectTemplate,
                bodyTemplate,
                providerTemplateId,
                variablesSchema,
                configPayload,
                publishedAt,
                publishedBy,
                createdBy,
                actorId,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public boolean supportsChannel(MessageChannel channel) {
        return channels.contains(channel);
    }

    public MessageChannel primaryChannel() {
        return channels.getFirst();
    }

    private static String defaultJsonObject(String value) {
        return value == null || value.isBlank() ? "{}" : value;
    }

    private static List<MessageChannel> normalizeChannels(List<MessageChannel> channels) {
        List<MessageChannel> normalized = channels.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("channels must not be empty");
        }
        return List.copyOf(normalized);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositive(Long value, String message) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requireNullablePositive(Long value, String message) {
        if (value != null && value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }
}
