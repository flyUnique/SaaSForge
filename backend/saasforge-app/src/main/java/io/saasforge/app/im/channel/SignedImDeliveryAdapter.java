package io.saasforge.app.im.channel;

import io.saasforge.app.im.provider.ImProviderDelivery;
import io.saasforge.error.ApplicationException;
import io.saasforge.im.core.ImBindingStatus;
import io.saasforge.im.core.ImChannelStatus;
import io.saasforge.im.core.ImChannelType;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImConfigurationRepository;
import io.saasforge.im.port.ImDeliveryPort;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** The app verifies the real claim and recipient immediately before signing and one bounded exchange. */
public final class SignedImDeliveryAdapter implements ImDeliveryPort {
    private final ImConfigurationRepository configurations;
    private final ImSignedChannelKeys keys;
    private final ImDestinationPolicy destinations;
    private final ImHttpTransport transport;
    private final ObjectMapper json;
    private final Clock clock;
    private final ImProviderDelivery providers;

    public SignedImDeliveryAdapter(ImConfigurationRepository configurations, ImSignedChannelKeys keys,
            ImDestinationPolicy destinations, ImHttpTransport transport, ObjectMapper json, Clock clock) {
        this(configurations, keys, destinations, transport, json, clock, null);
    }

    public SignedImDeliveryAdapter(ImConfigurationRepository configurations, ImSignedChannelKeys keys,
            ImDestinationPolicy destinations, ImHttpTransport transport, ObjectMapper json, Clock clock,
            ImProviderDelivery providers) {
        this.providers = providers;
        this.configurations = configurations; this.keys = keys; this.destinations = destinations;
        this.transport = transport; this.json = json; this.clock = clock;
    }

    @Override public Result deliver(Delivery delivery) {
        if (delivery.channel().type() == ImChannelType.PROVIDER && providers != null) {
            return providers.deliver(delivery);
        }
        try {
            var channel = delivery.channel();
            ImRules.require(channel.type() == ImChannelType.SIGNED_HTTP && channel.status() == ImChannelStatus.ACTIVE
                    && delivery.scope().tenantId().equals(channel.tenantId())
                    && delivery.scope().sourceAppId().equals(channel.sourceAppId())
                    && channel.equals(configurations.findChannel(delivery.scope(), channel.id()))
                    && delivery.claim() != null && delivery.externalBindingId() != null, "IM_DELIVERY_TARGET_DENIED");
            var binding = configurations.findExternalBinding(delivery.scope(), delivery.externalBindingId());
            ImRules.require(binding != null && binding.status() == ImBindingStatus.ACTIVE
                    && channel.id().equals(binding.channelId()) && delivery.recipientId().equals(binding.principalId())
                    && binding.sessionId().equals(delivery.recipientSessionId()), "IM_DELIVERY_BINDING_DENIED");
            var destination = destinations.approve(channel.destination());
            var body = json.createObjectNode().put("protocol", "IM-HTTP/1").put("deliveryKey", delivery.deliveryKey())
                    .put("conversation", delivery.externalConversationKey()).put("recipient", binding.externalSubject())
                    .put("messageId", delivery.messageId().toString()).put("visibility", "RECIPIENT");
            body.set("content", json.valueToTree(delivery.content()));
            byte[] bytes = json.writeValueAsBytes(body);
            ImRules.require(bytes.length <= ImSignedProtocol.MAX_BODY_BYTES, "IM_DELIVERY_BODY_TOO_LARGE");
            return keys.send(delivery, binding, bytes,
                    (timestamp, signature, deadline) -> post(delivery, destination, bytes, timestamp, signature, deadline));
        } catch (TransportUncertain uncertain) {
            return unknown();
        } catch (ImException denied) {
            return new Result(Outcome.REJECTED, null, denied.code());
        } catch (JacksonException invalid) {
            return new Result(Outcome.REJECTED, null, "IM_DELIVERY_BODY_INVALID");
        } catch (ApplicationException denied) {
            return switch (denied.errorType()) {
                case UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, BAD_REQUEST ->
                        new Result(Outcome.REJECTED, null, "IM_DELIVERY_CREDENTIAL_DENIED");
                default -> new Result(Outcome.RETRYABLE, null, "IM_DELIVERY_PREFLIGHT_UNAVAILABLE");
            };
        } catch (RuntimeException unavailable) {
            return new Result(Outcome.RETRYABLE, null, "IM_DELIVERY_PREFLIGHT_UNAVAILABLE");
        }
    }

    private ImHttpTransport.Response post(Delivery delivery, ImDestinationPolicy.Destination destination,
            byte[] body, String timestamp, String signature, Instant deadline) {
        Duration budget = Duration.between(clock.instant(), deadline);
        ImRules.require(!budget.isZero() && !budget.isNegative(), "IM_DELIVERY_CLAIM_STALE");
        var request = new ImHttpTransport.Request(destination.uri(), destination.addresses(), Map.of(
                "X-Im-Timestamp", timestamp, "X-Im-Signature", signature, "X-Im-Channel", delivery.channel().publicKey(),
                "Idempotency-Key", delivery.deliveryKey()), body, budget.compareTo(Duration.ofSeconds(10)) < 0
                        ? budget : Duration.ofSeconds(10));
        try {
            return transport.post(request);
        } catch (RuntimeException uncertain) {
            throw new TransportUncertain();
        }
    }

    private static final class TransportUncertain extends RuntimeException { }

    private static Result unknown() { return new Result(Outcome.UNKNOWN, null, "IM_HTTP_ACCEPTANCE_UNKNOWN"); }
}
