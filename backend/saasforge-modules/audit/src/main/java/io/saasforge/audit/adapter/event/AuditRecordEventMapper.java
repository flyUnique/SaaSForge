package io.saasforge.audit.adapter.event;

import io.saasforge.audit.domain.AuditLogRecord;
import io.saasforge.audit.domain.AuditPayloadPolicyGuard;
import io.saasforge.audit.event.AuditOutcome;
import io.saasforge.audit.event.AuditPayloadPersistencePolicy;
import io.saasforge.audit.event.AuditPayloadSensitivity;
import io.saasforge.audit.event.AuditRetentionClass;
import io.saasforge.audit.event.AuditRecordEvent;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AuditRecordEventMapper {

    private static final long OPERATIONAL_RETENTION_DAYS = 365;
    private static final long SECURITY_RETENTION_DAYS = 730;

    public AuditLogRecord toRecord(EventEnvelope envelope) {
        EventEnvelope requiredEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        if (!AuditRecordEvent.EVENT_TYPE.equals(requiredEnvelope.eventType()) || requiredEnvelope.schemaVersion() != 2) {
            throw new IllegalArgumentException("unsupported audit event schema version");
        }
        Map<String, Object> payload = requiredEnvelope.payload();
        if (payload.containsKey("appId")) {
            throw new IllegalArgumentException("legacy audit appId is not supported");
        }
        AuditPayloadSensitivity sensitivity = enumValue(
                payload,
                "payloadSensitivity",
                AuditPayloadSensitivity.class
        );
        AuditPayloadPersistencePolicy policy = enumValue(
                payload,
                "payloadPersistencePolicy",
                AuditPayloadPersistencePolicy.class
        );
        AuditRetentionClass retentionClass = enumValue(
                payload,
                "retentionClass",
                AuditRetentionClass.class
        );
        String action = requiredText(payload, "action");
        String resourceType = requiredText(payload, "resourceType");
        Instant occurredAt = instantValue(payload, "occurredAt");
        Map<String, String> context = requiredEnvelope.context();
        ExecutionScope scope = ExecutionScope.valueOf(requiredContextText(context, "executionScope"));
        Long tenantId = contextLong(context, "tenantId");
        Long sourceAppId = context.get("sourceAppId") == null ? null : contextLong(context, "sourceAppId");
        scope.validate(tenantId, sourceAppId);
        PrincipalType actorType = PrincipalType.valueOf(requiredContextText(context, "actorType"));
        Long actorId = context.get("actorId") == null ? null : contextLong(context, "actorId");
        if (actorId == null) {
            if (actorType != PrincipalType.SYSTEM && actorType != PrincipalType.ANONYMOUS) {
                throw new IllegalArgumentException("audit actor requires a registered identity or system/anonymous execution");
            }
            String reference = requiredContextText(context, "executionReference");
            if (!reference.equals(nestedPayload(payload).get("executionReference"))) {
                throw new IllegalArgumentException("audit execution reference does not match trusted context");
            }
        }
        if (!scope.name().equals(requiredText(payload, "executionScope"))
                || !Objects.equals(sourceAppId, payload.get("sourceAppId") == null ? null : requiredLong(payload, "sourceAppId"))
                || !tenantId.equals(requiredLong(payload, "tenantId"))
                || !actorType.name().equals(requiredText(payload, "actorType"))
                || !Objects.equals(actorId, payload.get("actorId") == null ? null : requiredLong(payload, "actorId"))) {
            throw new IllegalArgumentException("audit declaration does not match trusted event context");
        }
        return new AuditLogRecord(
                scope,
                sourceAppId,
                tenantId,
                requiredEnvelope.eventId(),
                requiredEnvelope.eventType(),
                requiredEnvelope.schemaVersion(),
                actorType.name(),
                actorId,
                context.get("actorName"),
                context.get("executionReference"),
                action,
                resourceType,
                optionalText(payload, "resourceId"),
                optionalText(payload, "resourceCode"),
                enumValue(payload, "outcome", AuditOutcome.class),
                optionalText(payload, "failureReason"),
                occurredAt,
                context.get("traceId"),
                optionalText(payload, "clientIp"),
                optionalText(payload, "userAgent"),
                sensitivity,
                policy,
                retentionClass,
                retentionUntil(payload, retentionClass, occurredAt),
                null,
                persistedPayload(payload, action, resourceType, policy, sensitivity),
                requiredEnvelope.occurredAt()
        );
    }

    private static Instant retentionUntil(
            Map<String, Object> payload,
            AuditRetentionClass retentionClass,
            Instant occurredAt
    ) {
        Instant explicitDeadline = optionalInstantValue(payload, "retentionUntil");
        if (explicitDeadline != null) {
            return explicitDeadline;
        }
        return switch (retentionClass) {
            case OPERATIONAL -> occurredAt.plusSeconds(OPERATIONAL_RETENTION_DAYS * 24 * 60 * 60);
            case SECURITY -> occurredAt.plusSeconds(SECURITY_RETENTION_DAYS * 24 * 60 * 60);
            case REGULATED -> null;
        };
    }

    private static Map<String, Object> persistedPayload(
            Map<String, Object> payload,
            String action,
            String resourceType,
            AuditPayloadPersistencePolicy policy,
            AuditPayloadSensitivity sensitivity
    ) {
        if (policy == AuditPayloadPersistencePolicy.NONE) {
            return Map.of();
        }

        return AuditPayloadPolicyGuard.validate(
                action,
                resourceType,
                sensitivity,
                policy,
                nestedPayload(payload)
        );
    }

    private static Map<String, Object> nestedPayload(Map<String, Object> payload) {
        Object value = payload.get("payload");
        if (!(value instanceof Map<?, ?> nestedPayload)) {
            throw new IllegalArgumentException("payload must contain an object payload");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        nestedPayload.forEach((key, nestedValue) -> result.put(String.valueOf(key), nestedValue));
        return Map.copyOf(result);
    }

    private static String requiredContextText(Map<String, String> context, String field) {
        String value = context.get(field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("audit event context requires " + field);
        }
        return value;
    }

    private static Long contextLong(Map<String, String> context, String field) {
        return LongValueContract.positiveString(requiredContextText(context, field), field);
    }

    private static Long requiredLong(Map<String, Object> payload, String fieldName) {
        Object raw = payload.get(fieldName);
        if (raw instanceof String) {
            return LongValueContract.positiveString(raw, fieldName);
        }
        long value = LongValueContract.nonNegativeNumber(raw, fieldName);
        if (value == 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
        return value;
    }

    private static String requiredText(Map<String, Object> payload, String fieldName) {
        String value = optionalText(payload, fieldName);
        if (value == null) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private static String optionalText(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    private static Instant instantValue(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Instant.parse(text);
        }
        throw new IllegalArgumentException(fieldName + " must be an instant");
    }

    private static Instant optionalInstantValue(Map<String, Object> payload, String fieldName) {
        Object value = payload.get(fieldName);
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof String text && !text.isBlank()) {
            return Instant.parse(text);
        }
        throw new IllegalArgumentException(fieldName + " must be an instant");
    }

    private static <T extends Enum<T>> T enumValue(
            Map<String, Object> payload,
            String fieldName,
            Class<T> enumType
    ) {
        Object value = payload.get(fieldName);
        if (enumType.isInstance(value)) {
            return enumType.cast(value);
        }
        if (value instanceof String text && !text.isBlank()) {
            return Enum.valueOf(enumType, text);
        }
        throw new IllegalArgumentException(fieldName + " must be a " + enumType.getSimpleName());
    }
}
