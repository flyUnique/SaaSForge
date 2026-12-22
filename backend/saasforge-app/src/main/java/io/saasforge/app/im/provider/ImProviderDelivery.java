package io.saasforge.app.im.provider;

import io.saasforge.app.im.security.ImApplicationPolicy;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImMessageKind;
import io.saasforge.im.port.ImDeliveryPort;
import io.saasforge.im.port.ImIdentityPort;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.stream.Collectors;

public final class ImProviderDelivery {
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(12);
    private final ImProviderStore store;
    private final ImProviderRegistry registry;
    private final ImProviderAdapter.Transport transport;
    private final ImIdentityPort identities;
    private final ImApplicationPolicy policy;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final ImProviderAttachments attachments;
    private final DingTalkCardDelivery cards;

    ImProviderDelivery(ImProviderStore store, ImProviderRegistry registry, ImProviderAdapter.Transport transport,
            ImIdentityPort identities, ImApplicationPolicy policy, TransactionOperations transactions, Clock clock) {
        this(store, registry, transport, identities, policy, transactions, clock, null, null);
    }

    ImProviderDelivery(ImProviderStore store, ImProviderRegistry registry, ImProviderAdapter.Transport transport,
            ImIdentityPort identities, ImApplicationPolicy policy, TransactionOperations transactions, Clock clock,
            ImProviderAttachments attachments, DingTalkCardDelivery cards) {
        this.store = store;
        this.registry = registry;
        this.transport = transport;
        this.identities = identities;
        this.policy = policy;
        this.transactions = transactions;
        this.clock = clock;
        this.attachments = attachments;
        this.cards = cards;
    }

    public ImDeliveryPort.Result deliver(ImDeliveryPort.Delivery delivery) {
        String text = delivery.content().parts().stream().filter(part -> part.kind() == ImMessageKind.TEXT)
                .map(part -> part.text()).collect(Collectors.joining("\n"));
        boolean hasAttachments = delivery.content().parts().stream().anyMatch(part -> part.kind() == ImMessageKind.ATTACHMENT);
        if (text.isBlank() && !hasAttachments) { return result(ImProviderAdapter.SendResult.rejected("IM_PROVIDER_TEXT_REQUIRED")); }
        if (cards != null) {
            var card = cards.deliver(delivery);
            if (card != null) { return card; }
        }
        ImProviderAdapter.Config config;
        ImProviderAdapter adapter;
        JsonNode address;
        List<ImProviderAdapter.AttachmentData> media;
        try {
            var connection = store.find(ImProviderStore.Key.of(delivery.channel()));
            if (connection == null) { return result(ImProviderAdapter.SendResult.rejected("IM_PROVIDER_CHANNEL_DENIED")); }
            adapter = registry.require(connection.provider());
            config = store.config(connection);
            address = store.deliveryAddress(delivery, clock.instant());
            if (address == null) { return result(ImProviderAdapter.SendResult.rejected("IM_PROVIDER_DELIVERY_DENIED")); }
            if (hasAttachments && (attachments == null || !adapter.supportsAttachmentSend(config.mode()))) {
                return result(ImProviderAdapter.SendResult.rejected("IM_PROVIDER_ATTACHMENT_SEND_UNSUPPORTED"));
            }
            media = hasAttachments ? attachments.outbound(policy.currentForRead(identities.validate(identity(delivery))),
                    delivery.content()) : List.of();
        } catch (ImException denied) {
            return result(ImProviderAdapter.SendResult.rejected(denied.code()));
        } catch (RuntimeException unavailable) {
            return result(ImProviderAdapter.SendResult.retryable("IM_PROVIDER_PREFLIGHT_UNAVAILABLE"));
        }
        var exchange = new DeliveryExchange(delivery, config);
        try {
            var outcome = media.isEmpty() ? adapter.send(config, address, text, delivery.deliveryKey(), exchange)
                    : adapter.sendAttachments(config, address, text, media, delivery.deliveryKey(), exchange);
            if (outcome.outcome() == ImDeliveryPort.Outcome.ACCEPTED && !exchange.admitted) {
                return result(ImProviderAdapter.SendResult.unknown("IM_PROVIDER_DELIVERY_UNKNOWN"));
            }
            return result(outcome);
        } catch (ImException denied) {
            if (!exchange.admitted) { return result(ImProviderAdapter.SendResult.rejected("IM_PROVIDER_DELIVERY_DENIED")); }
            return result(ImProviderAdapter.SendResult.unknown("IM_PROVIDER_DELIVERY_UNKNOWN"));
        } catch (RuntimeException failure) {
            return result(exchange.admitted ? ImProviderAdapter.SendResult.unknown("IM_PROVIDER_DELIVERY_UNKNOWN")
                    : ImProviderAdapter.SendResult.retryable("IM_PROVIDER_PREFLIGHT_UNAVAILABLE"));
        }
    }

    private final class DeliveryExchange implements ImProviderAdapter.Transport {
        private final ImDeliveryPort.Delivery delivery;
        private final ImProviderAdapter.Config config;
        private boolean admitted;

        private DeliveryExchange(ImDeliveryPort.Delivery delivery, ImProviderAdapter.Config config) {
            this.delivery = delivery;
            this.config = config;
        }

        @Override public void beforeDelivery() {
            config.requireCurrent();
            policy.currentForRead(identities.validate(identity(delivery)));
            if (admitted || !Boolean.TRUE.equals(transactions.execute(tx -> store.admitDelivery(delivery, clock)))) {
                throw new ImException("IM_PROVIDER_DELIVERY_DENIED");
            }
            admitted = true;
            remaining();
        }

        @Override public Response exchange(String method, URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            if (!admitted) { config.requireCurrent(); }
            Duration remaining = remaining();
            return remaining.compareTo(DEFAULT_TIMEOUT) >= 0 ? transport.exchange(method, uri, headers, body)
                    : transport.exchange(method, uri, headers, body, remaining);
        }

        @Override public Response exchange(String method, URI uri, Map<String, String> headers,
                byte[] body, Duration timeout) throws IOException, InterruptedException {
            if (!admitted) { config.requireCurrent(); }
            Duration remaining = remaining();
            return transport.exchange(method, uri, headers, body, timeout.compareTo(remaining) < 0 ? timeout : remaining);
        }

        @Override public Response upload(URI uri, Map<String, String> headers, byte[] body)
                throws IOException, InterruptedException {
            if (!admitted) { config.requireCurrent(); }
            Duration budget = remaining();
            return transport.upload(uri, headers, body, budget.compareTo(DEFAULT_TIMEOUT) < 0 ? budget : DEFAULT_TIMEOUT);
        }

        private Duration remaining() {
            Duration remaining = Duration.between(clock.instant(), delivery.claim().until());
            if (remaining.isNegative() || remaining.isZero()) { throw new ImException("IM_PROVIDER_DELIVERY_DENIED"); }
            return remaining;
        }
    }

    private static ImExecutionIdentity identity(ImDeliveryPort.Delivery delivery) {
        return new ImExecutionIdentity(delivery.identityReference(), delivery.scope(), delivery.recipientId(),
                delivery.recipientSessionId());
    }

    private static ImDeliveryPort.Result result(ImProviderAdapter.SendResult result) {
        return new ImDeliveryPort.Result(result.outcome(), result.receipt(), result.failureCode());
    }
}
