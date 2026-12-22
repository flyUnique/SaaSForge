package io.saasforge.notification.domain;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.retention.core.RetentionClass;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record MessageRequest(
        Long id,
        Long tenantId,
        Long sourceAppId,
        MessageRequestSource requestSource,
        String sourceEventId,
        String sourceEventType,
        Long ruleId,
        MessageType messageType,
        String bizType,
        String bizId,
        String idempotencyKey,
        MessageRequestStatus status,
        RetentionClass retentionClass,
        Instant retentionUntil,
        Instant contentRedactedAt,
        String variableSnapshot,
        String recipientSnapshot,
        String traceId,
        String createdByType,
        Long createdById,
        String executionReference,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo,
        Long ruleRevisionId,
        String mqBindingCode
) {

    private static final String EMPTY_RECIPIENT_SNAPSHOT = "{\"recipients\":[],\"strategies\":[]}";
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public MessageRequest {
        mqBindingCode = NotificationMqTargetCode.optional(mqBindingCode);
        if (ruleRevisionId != null && (ruleRevisionId <= 0 || requestSource != MessageRequestSource.EVENT || ruleId == null || ruleId <= 0)) {
            throw new IllegalArgumentException("Rule routing source requires an event and a positive rule revision");
        }
        if (mqBindingCode != null && requestSource != MessageRequestSource.MANUAL
                && (requestSource != MessageRequestSource.EVENT || ruleRevisionId == null)) {
            throw new IllegalArgumentException("Configured event routing requires its published rule revision");
        }
        Objects.requireNonNull(id, "id must not be null");
        requirePositive(tenantId, "tenantId must be positive");
        requirePositive(sourceAppId, "sourceAppId must be positive");
        Objects.requireNonNull(requestSource, "requestSource must not be null");
        Objects.requireNonNull(messageType, "messageType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(retentionClass, "retentionClass must not be null");
        if (retentionClass != NotificationRetentionPolicy.classify(messageType)
                && !(messageType == MessageType.TRANSACTIONAL && retentionClass == RetentionClass.REGULATED)) {
            throw new IllegalArgumentException("retentionClass must match messageType");
        }
        PrincipalType actorType = PrincipalType.valueOf(
                Objects.requireNonNull(createdByType, "createdByType must not be null"));
        if (createdById != null && createdById <= 0) {
            throw new IllegalArgumentException("registered message actor ID must be positive");
        }
        if ((actorType == PrincipalType.ANONYMOUS && createdById != null)
                || (actorType != PrincipalType.SYSTEM
                && actorType != PrincipalType.ANONYMOUS && createdById == null)) {
            throw new IllegalArgumentException("message request actor type and registered identity disagree");
        }
        if ((actorType == PrincipalType.SYSTEM
                || actorType == PrincipalType.ANONYMOUS) && createdById == null
                && (executionReference == null || executionReference.isBlank())) {
            throw new IllegalArgumentException("unregistered message actor requires execution provenance");
        }
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(bizType, "bizType must not be blank");
        requireText(bizId, "bizId must not be blank");
        requireText(idempotencyKey, "idempotencyKey must not be blank");
        variableSnapshot = defaultJsonObject(variableSnapshot);
        recipientSnapshot = validateRecipientSnapshot(recipientSnapshot);
        versionNo = versionNo == null ? 0L : versionNo;
    }

    public static MessageRequest create(
            Long id,
            Long tenantId,
            Long sourceAppId,
            MessageRequestSource requestSource,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            String variableSnapshot,
            String recipientSnapshot,
            String traceId,
            String createdByType,
            Long createdById,
            String executionReference,
            Instant now
    ) {
        return new MessageRequest(
                id,
                tenantId,
                sourceAppId,
                requestSource,
                sourceEventId,
                sourceEventType,
                ruleId,
                messageType,
                bizType,
                bizId,
                idempotencyKey,
                MessageRequestStatus.CREATED,
                NotificationRetentionPolicy.classify(messageType),
                null,
                null,
                variableSnapshot,
                recipientSnapshot,
                traceId,
                createdByType,
                createdById,
                executionReference,
                now,
                now,
                0L, null, null
        );
    }

    public static MessageRequest failed(
            Long id,
            Long tenantId,
            Long sourceAppId,
            MessageRequestSource requestSource,
            String sourceEventId,
            String sourceEventType,
            Long ruleId,
            MessageType messageType,
            String bizType,
            String bizId,
            String idempotencyKey,
            String variableSnapshot,
            String recipientSnapshot,
            String traceId,
            String createdByType,
            Long createdById,
            String executionReference,
            Instant now
    ) {
        return new MessageRequest(
                id,
                tenantId,
                sourceAppId,
                requestSource,
                sourceEventId,
                sourceEventType,
                ruleId,
                messageType,
                bizType,
                bizId,
                idempotencyKey,
                MessageRequestStatus.FAILED,
                NotificationRetentionPolicy.classify(messageType),
                null,
                null,
                variableSnapshot,
                recipientSnapshot,
                traceId,
                createdByType,
                createdById,
                executionReference,
                now,
                now,
                0L, null, null
        );
    }

    public MessageRequest complete(Instant now) {
        return withStatus(MessageRequestStatus.COMPLETED, now);
    }

    public MessageRequest partialFailed(Instant now) {
        return withStatus(MessageRequestStatus.PARTIAL_FAILED, now);
    }

    public MessageRequest failed(Instant now) {
        return withStatus(MessageRequestStatus.FAILED, now);
    }

    private MessageRequest withStatus(MessageRequestStatus nextStatus, Instant now) {
        return new MessageRequest(
                id, tenantId, sourceAppId, requestSource, sourceEventId, sourceEventType, ruleId,
                messageType, bizType, bizId, idempotencyKey, nextStatus,
                retentionClass, retentionUntil, contentRedactedAt, variableSnapshot,
                recipientSnapshot, traceId, createdByType, createdById, executionReference, createdAt, now, versionNo + 1, ruleRevisionId, mqBindingCode
        );
    }

    public MessageRequest withRetentionUntil(Instant deadline) {
        return new MessageRequest(
                id, tenantId, sourceAppId, requestSource, sourceEventId, sourceEventType, ruleId,
                messageType, bizType, bizId, idempotencyKey, status,
                retentionClass, Objects.requireNonNull(deadline, "deadline must not be null"),
                contentRedactedAt, variableSnapshot, recipientSnapshot, traceId,
                createdByType, createdById, executionReference, createdAt, updatedAt, versionNo + 1, ruleRevisionId, mqBindingCode
        );
    }

    public MessageRequest withVariableSnapshot(String snapshot) {
        return new MessageRequest(id, tenantId, sourceAppId, requestSource, sourceEventId, sourceEventType, ruleId,
                messageType, bizType, bizId, idempotencyKey, status, retentionClass, retentionUntil, contentRedactedAt,
                snapshot, recipientSnapshot, traceId, createdByType, createdById, executionReference,
                createdAt, updatedAt, versionNo, ruleRevisionId, mqBindingCode);
    }

    public MessageRequest retainAsRegulated(Instant deadline) {
        return new MessageRequest(id, tenantId, sourceAppId, requestSource, sourceEventId, sourceEventType, ruleId,
                messageType, bizType, bizId, idempotencyKey, status, RetentionClass.REGULATED, deadline, contentRedactedAt,
                variableSnapshot, recipientSnapshot, traceId, createdByType, createdById, executionReference,
                createdAt, updatedAt, versionNo + 1, ruleRevisionId, mqBindingCode);
    }

    public MessageRequest withRoutingSource(Long revisionId, String bindingCode) {
        return new MessageRequest(id, tenantId, sourceAppId, requestSource, sourceEventId, sourceEventType, ruleId, messageType, bizType, bizId, idempotencyKey, status, retentionClass, retentionUntil, contentRedactedAt, variableSnapshot, recipientSnapshot, traceId, createdByType, createdById, executionReference, createdAt, updatedAt, versionNo, revisionId, bindingCode);
    }

    private static String defaultJsonObject(String value) {
        return value == null || value.isBlank() ? "{}" : value;
    }

    private static String validateRecipientSnapshot(String value) {
        if (value == null || value.isBlank()) {
            return EMPTY_RECIPIENT_SNAPSHOT;
        }
        try {
            JsonNode snapshot = JSON.readTree(value);
            if (snapshot == null
                    || !snapshot.isObject()
                    || !snapshot.path("recipients").isArray()
                    || !snapshot.path("strategies").isArray()) {
                throw new IllegalArgumentException(
                        "recipientSnapshot must be an object with recipients and strategies arrays"
                );
            }
            return value;
        } catch (JacksonException exception) {
            throw new IllegalArgumentException(
                    "recipientSnapshot must be an object with recipients and strategies arrays",
                    exception
            );
        }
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
}
