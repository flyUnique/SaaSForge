package io.saasforge.messaging.core;

import io.saasforge.security.ExecutionScope;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record MessagePublishCommand(
        ExecutionScope executionScope,
        String channelCode,
        String messageKey,
        Long tenantId,
        Long sourceAppId,
        String traceId,
        Map<String, String> headers,
        String payload,
        MessageTargetSelector targetSelector
) {

    public MessagePublishCommand(ExecutionScope executionScope, String channelCode, String messageKey, Long tenantId,
            Long sourceAppId, String traceId, Map<String,String> headers, String payload) {
        this(executionScope,channelCode,messageKey,tenantId,sourceAppId,traceId,headers,payload,MessageTargetSelector.defaultTarget());
    }

    public MessagePublishCommand {
        Objects.requireNonNull(targetSelector,"target selector required");
        requireNonBlank(channelCode, "channelCode");
        requireNonBlank(messageKey, "messageKey");
        Objects.requireNonNull(executionScope, "executionScope must not be null").validate(tenantId, sourceAppId);
        requireNonBlank(traceId, "traceId");
        headers = MessageTransportHeaders.customHeaders(headers);
        requireNonBlank(payload, "payload");
    }

    private static void requireNonBlank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    public MessageEnvelope toEnvelope(String messageId, MessageBrokerType brokerType, Instant createdAt, MessageTargetReference target) {
        return new MessageEnvelope(executionScope,
                messageId,
                channelCode,
                messageKey,
                brokerType,
                tenantId,
                sourceAppId,
                traceId,
                headers,
                payload,
                createdAt,target);
    }
}
