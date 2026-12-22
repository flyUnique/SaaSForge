package io.saasforge.audit.application;

import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;

import java.time.Instant;

public record AuditLogView(
        String eventId,
        String eventType,
        int schemaVersion,
        String actorType,
        Long actorId,
        String actorName,
        String action,
        String resourceType,
        String resourceId,
        String resourceCode,
        AuditOutcome outcome,
        String failureReason,
        Instant occurredAt,
        String traceId,
        AuditPayloadSensitivity payloadSensitivity,
        AuditPayloadPersistencePolicy payloadPersistencePolicy,
        String payload,
        Instant createdAt
) {
}
