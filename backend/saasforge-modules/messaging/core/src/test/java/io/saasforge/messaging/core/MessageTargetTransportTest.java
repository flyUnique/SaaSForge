package io.saasforge.messaging.core;

import io.saasforge.security.ExecutionScope;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageTargetTransportTest {
    @Test void customHeadersCannotSupplyTargetOrObservedSourceIdentity() {
        for (var key:List.of("messagingProtocol","bindingScope","bindingAppId","bindingRevisionId","connectionId","connectionRevisionId","subscriptionId","subscriptionRevisionId")) {
            assertThatThrownBy(() -> new MessagePublishCommand(ExecutionScope.APP,"async-job","key",1L,11L,"trace",Map.of(key,"forged"),"{}"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reserved message header");
        }
    }
    @Test void targetHeadersRoundTripWithoutAcceptingMissingProtocolOrContradictoryScope() {
        var target=MessagingTestTargets.reference(ExecutionScope.APP,11L);
        var envelope=new MessageEnvelope(ExecutionScope.APP,"msg","async-job","key",MessageBrokerType.KAFKA,1L,11L,"trace",Map.of(),"{}",Instant.EPOCH,target);
        var headers=MessageTransportHeaders.transportHeaders(envelope);
        assertThat(MessageTransportHeaders.targetReference(headers)).isEqualTo(target);
        assertThat(headers).containsEntry("messagingProtocol","2").containsEntry("connectionId","101").doesNotContainKey("subscriptionId");
        var incomplete=new java.util.LinkedHashMap<>(headers);incomplete.remove("messagingProtocol");
        assertThatThrownBy(() -> MessageTransportHeaders.targetReference(incomplete)).hasMessageContaining("protocol");
        var forged=new java.util.LinkedHashMap<>(headers);forged.put("bindingScope","GLOBAL");
        assertThatThrownBy(() -> MessageTransportHeaders.targetReference(forged)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void canonicalPublisherIdentityAcceptsEquivalentTypedIdsAndInstants() {
        for (var broker : MessageBrokerType.values()) {
            var original = new MessageEnvelope(ExecutionScope.APP, "msg", "async-job", "key", broker,
                    1L, 11L, "trace", Map.of("x-publisher", "exact"), "{\"value\":1}", Instant.EPOCH,
                    MessagingTestTargets.reference(ExecutionScope.APP, 11L));
            var headers = new java.util.LinkedHashMap<>(MessageTransportHeaders.transportHeaders(original));
            for (String key : List.of("tenantId", "sourceAppId", "bindingAppId", "bindingRevisionId", "connectionId", "connectionRevisionId")) {
                headers.put(key, "00" + headers.get(key));
            }
            headers.put("createdAt", "1970-01-01T01:00:00.000000000+01:00");
            var parsed = MessageTransportHeaders.envelope(broker, headers, original.payload());
            assertThat(parsed).isEqualTo(original);
            assertThat(MessageTransportHeaders.frameDigest(parsed)).isEqualTo(MessageTransportHeaders.frameDigest(original));
        }
    }
    @Test void onlyRabbitMutableProtocolFieldsAreExcludedFromPublicationIdentity() {
        for (var broker : MessageBrokerType.values()) {
            var original = new MessageEnvelope(ExecutionScope.APP, "msg", "async-job", "key", broker,
                    1L, 11L, "trace", Map.of("x-publisher", "exact"), "{}", Instant.EPOCH,
                    MessagingTestTargets.reference(ExecutionScope.APP, 11L));
            for (String name : List.of("x-delivery-count", "x-acquired-count", "x-death",
                    "x-first-death-queue", "x-first-death-reason", "x-first-death-exchange",
                    "x-last-death-queue", "x-last-death-reason", "x-last-death-exchange",
                    "spring_returned_message_correlation", "spring_listener_return_correlation", "x-death-custom")) {
                var headers = new java.util.LinkedHashMap<>(MessageTransportHeaders.transportHeaders(original));
                headers.put(name, "publisher-supplied");
                var supplied = MessageTransportHeaders.envelope(broker, headers, original.payload());
                headers.put(name, "broker-mutated");
                var mutated = MessageTransportHeaders.envelope(broker, headers, original.payload());
                assertThat(supplied.headers()).containsEntry(name, "publisher-supplied");
                assertThat(mutated.headers()).containsEntry(name, "broker-mutated");
                if (broker == MessageBrokerType.RABBITMQ && !name.equals("x-death-custom")) {
                    assertThat(MessageTransportHeaders.frameDigest(supplied)).isEqualTo(MessageTransportHeaders.frameDigest(original));
                    assertThat(MessageTransportHeaders.frameDigest(mutated)).isEqualTo(MessageTransportHeaders.frameDigest(original));
                } else {
                    assertThat(MessageTransportHeaders.frameDigest(supplied)).isNotEqualTo(MessageTransportHeaders.frameDigest(original));
                    assertThat(MessageTransportHeaders.frameDigest(mutated)).isNotEqualTo(MessageTransportHeaders.frameDigest(supplied));
                }
            }
        }
    }

    @Test void publisherCannotInjectReceiveOnlySubscriptionHeaders() {
        var original = new MessageEnvelope(ExecutionScope.APP, "msg", "async-job", "key", MessageBrokerType.KAFKA,
                1L, 11L, "trace", Map.of(), "{}", Instant.EPOCH, MessagingTestTargets.reference(ExecutionScope.APP, 11L));
        for (var broker : MessageBrokerType.values()) {
            for (String name : List.of("subscriptionId", "subscriptionRevisionId")) {
                var headers = new java.util.LinkedHashMap<>(MessageTransportHeaders.transportHeaders(original));
                headers.put(name, "999");
                assertThatThrownBy(() -> MessageTransportHeaders.envelope(broker, headers, original.payload()))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

}
