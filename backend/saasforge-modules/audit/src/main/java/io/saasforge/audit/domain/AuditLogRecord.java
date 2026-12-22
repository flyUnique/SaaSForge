package io.saasforge.audit.domain;

import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRetentionClass;

import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record AuditLogRecord(
        ExecutionScope executionScope,
        Long sourceAppId,
        Long tenantId,
        String eventId,
        String eventType,
        int schemaVersion,
        String actorType,
        Long actorId,
        String actorName,
        String executionReference,
        String action,
        String resourceType,
        String resourceId,
        String resourceCode,
        AuditOutcome outcome,
        String failureReason,
        Instant occurredAt,
        String traceId,
        String clientIp,
        String userAgent,
        AuditPayloadSensitivity payloadSensitivity,
        AuditPayloadPersistencePolicy payloadPersistencePolicy,
        AuditRetentionClass retentionClass,
        Instant retentionUntil,
        Instant payloadRedactedAt,
        Map<String, Object> payload,
        Instant createdAt
) {

    public AuditLogRecord {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        eventId = requireText(eventId, "eventId");
        eventType = requireText(eventType, "eventType");
        if (schemaVersion <= 0) {
            throw new IllegalArgumentException("schemaVersion must be greater than zero");
        }
        actorType = requireText(actorType, "actorType");
        PrincipalType type = PrincipalType.valueOf(actorType);
        if (actorId == null) {
            if (type != PrincipalType.SYSTEM && type != PrincipalType.ANONYMOUS) {
                throw new IllegalArgumentException("registered audit actor id must not be null");
            }
            executionReference = requireText(executionReference, "executionReference");
        } else if (actorId <= 0 || type == PrincipalType.ANONYMOUS) {
            throw new IllegalArgumentException("registered audit actor id must be positive and cannot be anonymous");
        }
        action = requireText(action, "action");
        resourceType = requireText(resourceType, "resourceType");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(payloadSensitivity, "payloadSensitivity must not be null");
        Objects.requireNonNull(payloadPersistencePolicy, "payloadPersistencePolicy must not be null");
        Objects.requireNonNull(retentionClass, "retentionClass must not be null");
        if (retentionClass != AuditRetentionClass.REGULATED && retentionUntil == null) {
            throw new IllegalArgumentException("retentionUntil is required for non-regulated audit records");
        }
        payload = AuditPayloadPolicyGuard.validate(
                action,
                resourceType,
                payloadSensitivity,
                payloadPersistencePolicy,
                payload
        );
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
