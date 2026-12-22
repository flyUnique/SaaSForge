package io.saasforge.messaging.core;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record MessageEnvelope(
        ExecutionScope executionScope,
        String messageId,
        String channelCode,
        String messageKey,
        MessageBrokerType brokerType,
        Long tenantId,
        Long sourceAppId,
        String traceId,
        Map<String, String> headers,
        String payload,
        Instant createdAt,
        MessageTargetReference target
) {

    public MessageEnvelope {
        Objects.requireNonNull(target,"accepted target reference required");
        requireNonBlank(messageId, "messageId");
        requireNonBlank(channelCode, "channelCode");
        requireNonBlank(messageKey, "messageKey");
        Objects.requireNonNull(brokerType, "brokerType must not be null");
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        if ((target.bindingOwner().scope()==io.saasforge.metadata.MetadataScope.APP
                && !target.bindingOwner().appId().equals(sourceAppId))
                || (executionScope==ExecutionScope.PLATFORM && target.bindingOwner().scope()!=io.saasforge.metadata.MetadataScope.GLOBAL)) {
            throw new IllegalArgumentException("target owner does not match message execution scope");
        }
        requireNonBlank(traceId, "traceId");
        headers = MessageTransportHeaders.customHeaders(headers);
        requireNonBlank(payload, "payload");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    private static void requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
