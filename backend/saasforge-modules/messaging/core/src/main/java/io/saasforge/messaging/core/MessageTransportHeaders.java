package io.saasforge.messaging.core;

import io.saasforge.common.crypto.Sha256Digests;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Transport identity is produced from the validated envelope, never custom headers. */
public final class MessageTransportHeaders {

    private static final Set<String> RESERVED = Set.of(
            "messageId", "messageKey", "channelCode", "executionScope", "tenantId", "sourceAppId", "traceId", "createdAt", "messagingProtocol", "bindingScope", "bindingAppId", "bindingRevisionId",
            "connectionId", "connectionRevisionId", "subscriptionId", "subscriptionRevisionId"
    );

    // Protocol-owned mutable metadata is visible to handlers but cannot establish publisher identity.
    private static final Set<String> RABBIT_MUTABLE_HEADERS = Set.of(
            "x-delivery-count", "x-acquired-count", "x-death",
            "x-first-death-queue", "x-first-death-reason", "x-first-death-exchange",
            "x-last-death-queue", "x-last-death-reason", "x-last-death-exchange",
            "spring_returned_message_correlation", "spring_listener_return_correlation");

    /** Exact names to remove from both received and persisted publisher-header identity projections. */
    public static Set<String> mutableProtocolHeaders(MessageBrokerType broker) {
        return Objects.requireNonNull(broker, "broker required") == MessageBrokerType.RABBITMQ
                ? RABBIT_MUTABLE_HEADERS : Set.of();
    }

    /** Preserves the raw header contract; only the returned identity projection excludes mutable protocol facts. */
    public static Map<String, String> publisherHeaderIdentity(MessageBrokerType broker, Map<String, String> headers) {
        var identity = new TreeMap<>(Objects.requireNonNull(headers, "headers required"));
        mutableProtocolHeaders(broker).forEach(identity::remove);
        return Map.copyOf(identity);
    }

    private MessageTransportHeaders() {
    }

    public static boolean isReserved(String name) {
        return RESERVED.contains(name);
    }

    public static Map<String,String> transportHeaders(MessageEnvelope envelope) {
        Objects.requireNonNull(envelope,"envelope required");
        var values=new java.util.LinkedHashMap<>(envelope.headers());
        values.put("messagingProtocol","2");
        values.put("messageId",envelope.messageId()); values.put("messageKey",envelope.messageKey());
        values.put("channelCode",envelope.channelCode()); values.put("executionScope",envelope.executionScope().name());
        values.put("tenantId",envelope.tenantId().toString());
        if (envelope.sourceAppId()!=null) values.put("sourceAppId",envelope.sourceAppId().toString());
        values.put("traceId",envelope.traceId()); values.put("createdAt",envelope.createdAt().toString());
        var reference=envelope.target();
        values.put("bindingScope",reference.bindingOwner().scope().name());
        if (reference.bindingOwner().appId()!=null) values.put("bindingAppId",reference.bindingOwner().appId().toString());
        values.put("bindingRevisionId",reference.bindingRevisionId().toString());
        values.put("connectionId",reference.connectionId().toString());
        values.put("connectionRevisionId",reference.connectionRevisionId().toString());
        return Map.copyOf(values);
    }

    /**
     * Canonical publisher v2 envelope: typed IDs/Instant, original payload string and sorted publisher headers.
     * Only the identity projection excludes documented mutable protocol headers; the envelope remains unchanged.
     * Receive-slot identity is supplied separately; this is not a digest of literal wire bytes/header spelling.
     */
    public static String frameDigest(MessageEnvelope envelope) {
        var fields = new ArrayList<String>();
        fields.add("messaging.consume.frame.v1");
        fields.add(envelope.brokerType().name());
        fields.add(envelope.payload());
        new TreeMap<>(publisherHeaderIdentity(envelope.brokerType(), transportHeaders(envelope))).forEach((name,value) -> {
            fields.add(name);
            fields.add(value);
        });
        return Sha256Digests.framed(fields.toArray(String[]::new));
    }

    public static MessageTargetReference targetReference(Map<String,String> headers) {
        Objects.requireNonNull(headers,"transport headers required");
        if (!"2".equals(headers.get("messagingProtocol"))) throw new IllegalArgumentException("unsupported messaging protocol");
        try {
            var scope=io.saasforge.metadata.MetadataScope.valueOf(headers.get("bindingScope"));
            Long app=headers.containsKey("bindingAppId")?Long.valueOf(headers.get("bindingAppId")):null;
            return new MessageTargetReference(new io.saasforge.metadata.MetadataOwner(scope,app,null),
                    Long.valueOf(headers.get("bindingRevisionId")),Long.valueOf(headers.get("connectionId")),Long.valueOf(headers.get("connectionRevisionId")));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("invalid messaging target headers");
        }
    }

    public static MessageEnvelope envelope(MessageBrokerType broker, Map<String, String> headers, String payload) {
        try {
            // v2 publishers never emit these reserved fields. Only the registered SDK slot supplies them.
            if (headers.containsKey("subscriptionId") || headers.containsKey("subscriptionRevisionId")) {
                throw new IllegalArgumentException("receive-only subscription identity in publisher envelope");
            }
            Map<String, String> custom = new java.util.LinkedHashMap<>();
            headers.forEach((key, value) -> { if (!isReserved(key)) custom.put(key, value); });
            return new MessageEnvelope(io.saasforge.security.ExecutionScope.valueOf(headers.get("executionScope")),
                    headers.get("messageId"), headers.get("channelCode"), headers.get("messageKey"), broker,
                    Long.valueOf(headers.get("tenantId")), headers.containsKey("sourceAppId") ? Long.valueOf(headers.get("sourceAppId")) : null,
                    headers.get("traceId"), custom, payload, java.time.Instant.parse(headers.get("createdAt")), targetReference(headers));
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("invalid messaging transport envelope");
        }
    }

    public static Map<String, String> customHeaders(Map<String, String> headers) {
        Map<String, String> result = Map.copyOf(Objects.requireNonNull(headers, "headers must not be null"));
        for (String key : result.keySet()) {
            if (isReserved(key)) {
                throw new IllegalArgumentException("reserved message header: " + key);
            }
        }
        return result;
    }
}
