package io.saasforge.messaging.core;

import io.saasforge.security.ExecutionScope;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

public record MessageOutboxMessage(
        ExecutionScope executionScope,
        Long outboxId,
        Long tenantId,
        Long sourceAppId,
        String messageId,
        String messageKey,
        String channelCode,
        MessageBrokerType brokerType,
        String destinationPayload,
        String headersPayload,
        String payload,
        MessageOutboxStatus status,
        int attempts,
        int maxAttempts,
        Instant nextRunAt,
        Instant sentAt,
        String lastError,
        String traceId,
        long versionNo,
        Instant createdAt,
        Instant updatedAt,
        MessageTargetReference target
) {

    public MessageOutboxMessage {
        if (target==null && status!=MessageOutboxStatus.SENT && status!=MessageOutboxStatus.FAILED) {
            throw new IllegalArgumentException("active Outbox requires an accepted target reference");
        }
        java.util.Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
    }

    private static final int DEFAULT_MAX_ATTEMPTS = 10;
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    public static MessageOutboxMessage pending(MessageEnvelope envelope, MessageDestination destination, Instant now) {
        return pending(envelope, destination, now, DEFAULT_MAX_ATTEMPTS);
    }

    public static MessageOutboxMessage pending(
            MessageEnvelope envelope,
            MessageDestination destination,
            Instant now,
            int maxAttempts
    ) {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        MessageEnvelope effectiveEnvelope = java.util.Objects.requireNonNull(envelope, "envelope must not be null");
        MessageDestination effectiveDestination = java.util.Objects.requireNonNull(destination, "destination must not be null");
        Instant effectiveNow = java.util.Objects.requireNonNull(now, "now must not be null");
        return new MessageOutboxMessage(effectiveEnvelope.executionScope(),
                null,
                effectiveEnvelope.tenantId(),
                effectiveEnvelope.sourceAppId(),
                effectiveEnvelope.messageId(),
                effectiveEnvelope.messageKey(),
                effectiveEnvelope.channelCode(),
                effectiveEnvelope.brokerType(),
                write(effectiveDestination.values()),
                write(effectiveEnvelope.headers()),
                effectiveEnvelope.payload(),
                MessageOutboxStatus.PENDING,
                0,
                maxAttempts,
                effectiveNow,
                null,
                null,
                effectiveEnvelope.traceId(),
                0,
                effectiveEnvelope.createdAt(),
                effectiveNow,effectiveEnvelope.target());
    }

    public MessageEnvelope toEnvelope() {
        return new MessageEnvelope(executionScope,
                messageId,
                channelCode,
                messageKey,
                brokerType,
                tenantId,
                sourceAppId,
                traceId,
                read(headersPayload),
                payload,
                createdAt,target);
    }

    public MessageChannel toChannel() {
        return new MessageChannel(channelCode, brokerType, MessagePublishMode.RELIABLE_OUTBOX, new MessageDestination(read(destinationPayload)));
    }

    private static String write(Map<String, String> values) {
        try {
            return OBJECT_MAPPER.writeValueAsString(values);
        } catch (JacksonException ex) {
            throw new MessageException("failed to serialize message outbox metadata", ex);
        }
    }

    private static Map<String, String> read(String payload) {
        try {
            return OBJECT_MAPPER.readValue(payload, STRING_MAP);
        } catch (JacksonException ex) {
            throw new MessageException("failed to deserialize message outbox metadata", ex);
        }
    }
}
