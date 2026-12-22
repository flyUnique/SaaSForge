package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.Objects;

public record InboxMessage(
        Long id,
        Long tenantId,
        Long deliveryId,
        RecipientType recipientType,
        String recipientId,
        String title,
        String content,
        MessageContentFormat contentFormat,
        String bizType,
        String bizId,
        String actionPayload,
        InboxMessageStatus status,
        Instant readAt,
        Instant archivedAt,
        Instant createdAt,
        Instant updatedAt
) {

    public InboxMessage {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(deliveryId, "deliveryId must not be null");
        Objects.requireNonNull(recipientType, "recipientType must not be null");
        Objects.requireNonNull(contentFormat, "contentFormat must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(recipientId, "recipientId must not be blank");
        requireText(title, "title must not be blank");
        requireText(content, "content must not be blank");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        actionPayload = actionPayload == null || actionPayload.isBlank() ? "{}" : actionPayload;
    }

    public static InboxMessage unread(
            Long id,
            Long tenantId,
            Long deliveryId,
            RecipientType recipientType,
            String recipientId,
            String title,
            String content,
            MessageContentFormat contentFormat,
            String bizType,
            String bizId,
            String actionPayload,
            Instant now
    ) {
        return new InboxMessage(
                id,
                tenantId,
                deliveryId,
                recipientType,
                recipientId,
                title,
                content,
                contentFormat,
                bizType,
                bizId,
                actionPayload,
                InboxMessageStatus.UNREAD,
                null,
                null,
                now,
                now
        );
    }

    public static InboxMessage unread(
            Long id,
            Long tenantId,
            Long deliveryId,
            RecipientType recipientType,
            String recipientId,
            String title,
            String content,
            String bizType,
            String bizId,
            String actionPayload,
            Instant now
    ) {
        return unread(
                id, tenantId, deliveryId, recipientType, recipientId, title, content,
                MessageContentFormat.PLAIN_TEXT, bizType, bizId, actionPayload, now
        );
    }

    public InboxMessage markRead(Instant now) {
        if (status == InboxMessageStatus.READ) {
            return this;
        }
        return new InboxMessage(
                id, tenantId, deliveryId, recipientType, recipientId, title, content, contentFormat,
                bizType, bizId, actionPayload, InboxMessageStatus.READ, now, archivedAt, createdAt, now
        );
    }

    public InboxMessage archive(Instant now) {
        return new InboxMessage(
                id, tenantId, deliveryId, recipientType, recipientId, title, content, contentFormat,
                bizType, bizId, actionPayload, InboxMessageStatus.ARCHIVED, readAt, now, createdAt, now
        );
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
