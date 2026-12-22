package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record MessageDelivery(
        Long id,
        Long tenantId,
        Long requestId,
        MessageChannel channel,
        Long templateId,
        String templateCode,
        Integer templateVersion,
        MessageContentFormat contentFormat,
        RecipientType recipientType,
        String recipientId,
        String recipientAddressHash,
        String recipientAddressMask,
        boolean recipientAddressDirectAllowed,
        String subjectSnapshot,
        String bodySnapshot,
        String channelPayloadSnapshot,
        MessageDeliveryStatus status,
        Integer priority,
        Instant scheduledAt,
        Instant nextRetryAt,
        Integer attempts,
        Integer maxAttempts,
        String providerCode,
        Long channelAccountId,
        String providerMessageId,
        String providerStatus,
        String providerErrorCode,
        String providerErrorMessage,
        Instant sentAt,
        Instant deliveredAt,
        Instant failedAt,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo
) {

    public MessageDelivery {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(contentFormat, "contentFormat must not be null");
        Objects.requireNonNull(recipientType, "recipientType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(templateCode, "templateCode must not be blank");
        requireText(bodySnapshot, "bodySnapshot must not be blank");
        channelPayloadSnapshot = normalizeChannelPayloadSnapshot(channelPayloadSnapshot);
        if (templateVersion == null || templateVersion < 1) {
            throw new IllegalArgumentException("templateVersion must be positive");
        }
        priority = priority == null ? 0 : priority;
        attempts = attempts == null ? 0 : attempts;
        maxAttempts = maxAttempts == null ? 3 : maxAttempts;
        versionNo = versionNo == null ? 0L : versionNo;
    }

    public static MessageDelivery pending(
            Long id,
            Long tenantId,
            Long requestId,
            MessageChannel channel,
            Long templateId,
            String templateCode,
            Integer templateVersion,
            MessageContentFormat contentFormat,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean recipientAddressDirectAllowed,
            String subjectSnapshot,
            String bodySnapshot,
            String channelPayloadSnapshot,
            Long channelAccountId,
            Integer priority,
            Instant now
    ) {
        return new MessageDelivery(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                contentFormat,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot,
                bodySnapshot,
                channelPayloadSnapshot,
                MessageDeliveryStatus.PENDING,
                priority,
                null,
                null,
                0,
                3,
                null,
                channelAccountId,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                now,
                now,
                0L
        );
    }

    public static MessageDelivery pending(
            Long id,
            Long tenantId,
            Long requestId,
            MessageChannel channel,
            Long templateId,
            String templateCode,
            Integer templateVersion,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            String subjectSnapshot,
            String bodySnapshot,
            Integer priority,
            Instant now
    ) {
        return pending(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                false,
                subjectSnapshot,
                bodySnapshot,
                "{}",
                null,
                priority,
                now
        );
    }

    public static MessageDelivery pending(
            Long id,
            Long tenantId,
            Long requestId,
            MessageChannel channel,
            Long templateId,
            String templateCode,
            Integer templateVersion,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean recipientAddressDirectAllowed,
            String subjectSnapshot,
            String bodySnapshot,
            Integer priority,
            Instant now
    ) {
        return pending(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot,
                bodySnapshot,
                "{}",
                null,
                priority,
                now
        );
    }

    public static MessageDelivery pending(
            Long id,
            Long tenantId,
            Long requestId,
            MessageChannel channel,
            Long templateId,
            String templateCode,
            Integer templateVersion,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean recipientAddressDirectAllowed,
            String subjectSnapshot,
            String bodySnapshot,
            String channelPayloadSnapshot,
            Integer priority,
            Instant now
    ) {
        return pending(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot,
                bodySnapshot,
                channelPayloadSnapshot,
                null,
                priority,
                now
        );
    }

    public static MessageDelivery pending(
            Long id,
            Long tenantId,
            Long requestId,
            MessageChannel channel,
            Long templateId,
            String templateCode,
            Integer templateVersion,
            RecipientType recipientType,
            String recipientId,
            String recipientAddressHash,
            String recipientAddressMask,
            boolean recipientAddressDirectAllowed,
            String subjectSnapshot,
            String bodySnapshot,
            String channelPayloadSnapshot,
            Long channelAccountId,
            Integer priority,
            Instant now
    ) {
        return pending(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                MessageContentFormat.PLAIN_TEXT,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot,
                bodySnapshot,
                channelPayloadSnapshot,
                channelAccountId,
                priority,
                now
        );
    }

    public MessageDelivery markSending(Instant now) {
        return copy(
                MessageDeliveryStatus.SENDING,
                attempts + 1,
                providerCode,
                channelAccountId,
                providerMessageId,
                providerStatus,
                null,
                null,
                null,
                now
        );
    }

    public MessageDelivery markSent(
            String providerCode,
            Long channelAccountId,
            String providerMessageId,
            String providerStatus,
            Instant now
    ) {
        return new MessageDelivery(
                id,
                tenantId,
                requestId,
                channel,
                templateId,
                templateCode,
                templateVersion,
                contentFormat,
                recipientType,
                recipientId,
                recipientAddressHash,
                recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot,
                bodySnapshot,
                channelPayloadSnapshot,
                MessageDeliveryStatus.SENT,
                priority,
                scheduledAt,
                null,
                attempts,
                maxAttempts,
                providerCode,
                channelAccountId,
                providerMessageId,
                providerStatus,
                null,
                null,
                now,
                null,
                null,
                createdAt,
                now,
                versionNo + 1
        );
    }

    public MessageDelivery markDelivered(String providerStatus, Instant now) {
        return new MessageDelivery(
                id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot, bodySnapshot, channelPayloadSnapshot, MessageDeliveryStatus.DELIVERED, priority,
                scheduledAt, null, attempts, maxAttempts, providerCode, channelAccountId,
                providerMessageId, providerStatus, null, null, sentAt, now, null,
                createdAt, now, versionNo + 1
        );
    }

    public MessageDelivery markFailed(String errorCode, String errorMessage, Instant nextRetryAt, Instant now) {
        return markFailed(errorCode, errorMessage, providerStatus, nextRetryAt, now);
    }

    public MessageDelivery markFailed(
            String errorCode,
            String errorMessage,
            String providerStatus,
            Instant nextRetryAt,
            Instant now
    ) {
        MessageDeliveryStatus nextStatus = attempts < maxAttempts ? MessageDeliveryStatus.RETRYING : MessageDeliveryStatus.FAILED;
        return failed(nextStatus, errorCode, errorMessage, providerStatus, nextRetryAt, now);
    }

    public MessageDelivery markFailedPermanently(
            String errorCode,
            String errorMessage,
            String providerStatus,
            Instant now
    ) {
        return failed(MessageDeliveryStatus.FAILED, errorCode, errorMessage, providerStatus, null, now);
    }

    public MessageDelivery markProviderAcceptanceUnknown(Instant now) {
        return switch (channel) {
            case EMAIL -> failed(MessageDeliveryStatus.UNKNOWN, "EMAIL_ACCEPTANCE_UNKNOWN",
                    "SMTP acceptance is unknown", "UNKNOWN", null, now);
            case SMS -> failed(MessageDeliveryStatus.UNKNOWN, "SMS_ACCEPTANCE_UNKNOWN",
                    "SMS acceptance is unknown", "UNKNOWN", null, now);
            case DINGTALK -> failed(MessageDeliveryStatus.UNKNOWN, "DINGTALK_ACCEPTANCE_UNKNOWN",
                    "DingTalk robot acceptance is unknown", "UNKNOWN", null, now);
            default -> throw new IllegalStateException("NOTIFICATION_PROVIDER_EFFECT_UNSUPPORTED");
        };
    }

    public MessageDelivery markHttpAbandoned(Instant now) {
        if (channel!=MessageChannel.HTTP_CALLBACK || status!=MessageDeliveryStatus.UNKNOWN) throw new IllegalStateException("HTTP_UNKNOWN_REQUIRED");
        return failed(MessageDeliveryStatus.CANCELLED,"HTTP_ABANDONED","Remote effect remains unknown",null,null,now);
    }
    public MessageDelivery resumeHttp(Instant now) {
        if (channel!=MessageChannel.HTTP_CALLBACK || status!=MessageDeliveryStatus.UNKNOWN) throw new IllegalStateException("HTTP_UNKNOWN_REQUIRED");
        return copy(MessageDeliveryStatus.PENDING,0,providerCode,channelAccountId,null,null,null,null,null,now);
    }

    public MessageDelivery markUnknown(String code, Instant now) {
        return failed(MessageDeliveryStatus.UNKNOWN, code, "HTTP outcome requires reconciliation", null, null, now);
    }

    private MessageDelivery failed(
            MessageDeliveryStatus nextStatus,
            String errorCode,
            String errorMessage,
            String providerStatus,
            Instant nextRetryAt,
            Instant now
    ) {
        return new MessageDelivery(
                id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot, bodySnapshot, channelPayloadSnapshot, nextStatus, priority, scheduledAt, nextRetryAt,
                attempts, maxAttempts, providerCode, channelAccountId, providerMessageId,
                providerStatus, errorCode, errorMessage, sentAt, deliveredAt, now,
                createdAt, now, versionNo + 1
        );
    }

    public MessageDelivery markSuppressed(SuppressionReason reason, Map<String, String> context, Instant now) {
        Objects.requireNonNull(reason, "reason must not be null");
        String message = context == null || context.isEmpty() ? "{}" : context.toString();
        return new MessageDelivery(
                id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot, bodySnapshot, channelPayloadSnapshot, MessageDeliveryStatus.SUPPRESSED, priority,
                scheduledAt, null, attempts, maxAttempts, providerCode, channelAccountId,
                providerMessageId, providerStatus, reason.name(), message, sentAt,
                deliveredAt, now, createdAt, now, versionNo + 1
        );
    }

    private MessageDelivery copy(
            MessageDeliveryStatus status,
            Integer attempts,
            String providerCode,
            Long channelAccountId,
            String providerMessageId,
            String providerStatus,
            String errorCode,
            String errorMessage,
            Instant failedAt,
            Instant now
    ) {
        return new MessageDelivery(
                id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat,
                recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed,
                subjectSnapshot, bodySnapshot, channelPayloadSnapshot, status, priority, scheduledAt, nextRetryAt,
                attempts, maxAttempts, providerCode, channelAccountId, providerMessageId,
                providerStatus, errorCode, errorMessage, sentAt, deliveredAt, failedAt,
                createdAt, now, versionNo + 1
        );
    }

    public MessageDelivery withSnapshots(String subject, String body, String payload) {
        return new MessageDelivery(id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat, recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed, subject, body, payload, status, priority, scheduledAt, nextRetryAt,
                attempts, maxAttempts, providerCode, channelAccountId, providerMessageId, providerStatus,
                providerErrorCode, providerErrorMessage, sentAt, deliveredAt, failedAt, createdAt, updatedAt, versionNo);
    }

    public MessageDelivery withoutSecretProviderDetails() {
        return new MessageDelivery(id, tenantId, requestId, channel, templateId, templateCode, templateVersion,
                contentFormat, recipientType, recipientId, recipientAddressHash, recipientAddressMask,
                recipientAddressDirectAllowed, subjectSnapshot, bodySnapshot, channelPayloadSnapshot, status, priority,
                scheduledAt, nextRetryAt, attempts, maxAttempts, providerCode, channelAccountId, providerMessageId,
                null, providerErrorCode == null ? null : "NOTIFICATION_PROVIDER_REJECTED",
                providerErrorCode == null ? null : "secret notification delivery failed",
                sentAt, deliveredAt, failedAt, createdAt, updatedAt, versionNo);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String normalizeChannelPayloadSnapshot(String value) {
        return value == null || value.isBlank() ? "{}" : value;
    }
}
