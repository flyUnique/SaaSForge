package io.saasforge.audit.event;

import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;

import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record AuditRecordEvent(
        ExecutionScope executionScope,
        Long sourceAppId,
        Long tenantId,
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
        String clientIp,
        String userAgent,
        AuditPayloadSensitivity payloadSensitivity,
        AuditPayloadPersistencePolicy payloadPersistencePolicy,
        AuditRetentionClass retentionClass,
        Instant retentionUntil,
        Map<String, Object> auditPayload
) implements DomainEvent {

    public static final String EVENT_TYPE = "audit.recorded";

    public AuditRecordEvent {
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        actorType = requireText(actorType, "actorType");
        PrincipalType type = PrincipalType.valueOf(actorType);
        if (actorId != null && (actorId <= 0 || type == PrincipalType.ANONYMOUS)) {
            throw new IllegalArgumentException("registered audit actor id must be positive and cannot be anonymous");
        }
        if (actorId == null && ((type != PrincipalType.SYSTEM && type != PrincipalType.ANONYMOUS) || auditPayload == null
                || !(auditPayload.get("executionReference") instanceof String reference) || reference.isBlank())) {
            throw new IllegalArgumentException("unregistered audit actor requires SYSTEM or ANONYMOUS and executionReference");
        }
        action = requireText(action, "action");
        resourceType = requireText(resourceType, "resourceType");
        Objects.requireNonNull(outcome, "outcome must not be null");
        Objects.requireNonNull(occurredAt, "occurredAt must not be null");
        Objects.requireNonNull(payloadSensitivity, "payloadSensitivity must not be null");
        Objects.requireNonNull(payloadPersistencePolicy, "payloadPersistencePolicy must not be null");
        Objects.requireNonNull(retentionClass, "retentionClass must not be null");
        auditPayload = deepCopyAndFreeze(Objects.requireNonNull(auditPayload, "auditPayload must not be null"));
        if (payloadPersistencePolicy == AuditPayloadPersistencePolicy.FULL_INTERNAL
                && payloadSensitivity != AuditPayloadSensitivity.PUBLIC
                && payloadSensitivity != AuditPayloadSensitivity.INTERNAL) {
            throw new IllegalArgumentException("FULL_INTERNAL payload persistence requires PUBLIC or INTERNAL sensitivity");
        }
    }

    public EventContext eventContext() {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("executionScope", executionScope.name());
        attributes.put("tenantId", tenantId.toString());
        if (sourceAppId != null) {
            attributes.put("sourceAppId", sourceAppId.toString());
        }
        attributes.put("actorType", actorType);
        if (actorId != null) {
            attributes.put("actorId", actorId.toString());
        } else {
            attributes.put("executionReference", (String) auditPayload.get("executionReference"));
        }
        if (actorName != null && !actorName.isBlank()) {
            attributes.put("actorName", actorName);
        }
        if (traceId != null && !traceId.isBlank()) {
            attributes.put("traceId", traceId);
        }
        return new EventContext(attributes);
    }

    @Override
    public String eventType() {
        return EVENT_TYPE;
    }

    @Override
    public int schemaVersion() {
        return 2;
    }

    @Override
    public String aggregateType() {
        return resourceType;
    }

    @Override
    public String aggregateId() {
        if (resourceId != null && !resourceId.isBlank()) {
            return resourceId;
        }
        if (resourceCode != null && !resourceCode.isBlank()) {
            return resourceCode;
        }
        return action;
    }

    @Override
    public Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("executionScope", executionScope.name());
        if (sourceAppId != null) payload.put("sourceAppId", sourceAppId);
        payload.put("tenantId", tenantId);
        payload.put("actorType", actorType);
        if (actorId != null) payload.put("actorId", actorId);
        if (actorName != null && !actorName.isBlank()) {
            payload.put("actorName", actorName);
        }
        payload.put("action", action);
        payload.put("resourceType", resourceType);
        if (resourceId != null && !resourceId.isBlank()) {
            payload.put("resourceId", resourceId);
        }
        if (resourceCode != null && !resourceCode.isBlank()) {
            payload.put("resourceCode", resourceCode);
        }
        payload.put("outcome", outcome.name());
        if (failureReason != null && !failureReason.isBlank()) {
            payload.put("failureReason", failureReason);
        }
        payload.put("occurredAt", occurredAt.toString());
        if (traceId != null && !traceId.isBlank()) {
            payload.put("traceId", traceId);
        }
        if (clientIp != null && !clientIp.isBlank()) {
            payload.put("clientIp", clientIp);
        }
        if (userAgent != null && !userAgent.isBlank()) {
            payload.put("userAgent", userAgent);
        }
        payload.put("payloadSensitivity", payloadSensitivity.name());
        payload.put("payloadPersistencePolicy", payloadPersistencePolicy.name());
        payload.put("retentionClass", retentionClass.name());
        if (retentionUntil != null) {
            payload.put("retentionUntil", retentionUntil.toString());
        }
        payload.put("payload", auditPayload);
        return Map.copyOf(payload);
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static Map<String, Object> deepCopyAndFreeze(Map<String, Object> payload) {
        Map<String, Object> copied = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String key = Objects.requireNonNull(entry.getKey(), "auditPayload key must not be null");
            copied.put(key, deepCopyAndFreeze(entry.getValue()));
        }
        return Map.copyOf(copied);
    }

    private static Object deepCopyAndFreeze(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copied = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("auditPayload object key must be a string");
                }
                copied.put(key, deepCopyAndFreeze(entry.getValue()));
            }
            return Map.copyOf(copied);
        }
        if (value instanceof Iterable<?> values) {
            List<Object> copied = new ArrayList<>();
            for (Object item : values) {
                copied.add(deepCopyAndFreeze(item));
            }
            return List.copyOf(copied);
        }
        return Objects.requireNonNull(value, "auditPayload value must not be null");
    }
}
