package io.saasforge.messaging.core;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessageModelTest {

    @Test void outboxPreservesTheEnvelopeTimestampInsteadOfRecreatingItAtInsertion() {
        var envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.APP, "msg", "async-job", "key", MessageBrokerType.KAFKA,
                2L, 11L, "trace", Map.of(), "{}", Instant.EPOCH, MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,11L));
        var pending = MessageOutboxMessage.pending(envelope, new MessageDestination(Map.of("topic","jobs")), Instant.EPOCH.plusSeconds(5));
        assertThat(pending.toEnvelope()).isEqualTo(envelope);
        assertThat(pending.nextRunAt()).isEqualTo(Instant.EPOCH.plusSeconds(5));
    }

    @Test
    void rejectsCustomHeadersThatCanOverrideTrustedTransportScope() {
        for (String key : java.util.List.of("executionScope", "tenantId", "sourceAppId", "traceId", "messageId", "createdAt")) {
            assertThatThrownBy(() -> new MessagePublishCommand(io.saasforge.security.ExecutionScope.PLATFORM,
                    "platform-event", "key-1", 1L, null, "trace-1", Map.of(key, "forged"), "{}"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("reserved message header");
        }
    }

    @Test
    void platformEnvelopePreservesScopeWithoutAnApp() {
        MessagePublishCommand command = new MessagePublishCommand(io.saasforge.security.ExecutionScope.PLATFORM,
                "platform-event", "key-1", 1L, null, "trace-1", Map.of(), "{}");
        MessageEnvelope envelope = command.toEnvelope("message-1", MessageBrokerType.KAFKA, Instant.EPOCH, MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.PLATFORM,null));
        assertThat(envelope.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
        assertThat(envelope.sourceAppId()).isNull();
        assertThatThrownBy(() -> new MessagePublishCommand(io.saasforge.security.ExecutionScope.PLATFORM,
                "platform-event", "key-1", 2L, null, "trace-1", Map.of(), "{}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void envelopeCopiesHeadersAndRequiresTenantAndSourceApp() {
        Map<String, String> headers = new java.util.LinkedHashMap<>();
        headers.put("eventType", "payment.succeeded");

        MessageEnvelope envelope = new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1",
                "domain-event",
                "event-1:listener",
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                headers,
                "{\"ok\":true}",
                Instant.parse("2026-07-23T00:00:00Z"),
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
        headers.put("mutated", "true");

        assertThat(envelope.headers()).containsEntry("eventType", "payment.succeeded");
        assertThat(envelope.headers()).doesNotContainKey("mutated");
        assertThat(envelope.tenantId()).isEqualTo(2L);
        assertThat(envelope.sourceAppId()).isEqualTo(1L);
    }

    @Test
    void publishCommandRejectsBlankChannelAndPayload() {
        assertThatThrownBy(() -> new MessagePublishCommand(io.saasforge.security.ExecutionScope.APP,
                "",
                "key-1",
                2L,
                1L,
                "trace-1",
                Map.of(),
                "{}")).isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> new MessagePublishCommand(io.saasforge.security.ExecutionScope.APP,
                "domain-event",
                "key-1",
                2L,
                1L,
                "trace-1",
                Map.of(),
                "")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void messageChannelRejectsBlankCodeAndMissingDependencies() {
        assertThatThrownBy(() -> new MessageChannel(
                " ",
                MessageBrokerType.ROCKETMQ,
                MessagePublishMode.DIRECT,
                new MessageDestination(Map.of())
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("channelCode must not be blank");

        assertThatThrownBy(() -> new MessageChannel(
                "domain-event",
                null,
                MessagePublishMode.DIRECT,
                new MessageDestination(Map.of())
        )).isInstanceOf(NullPointerException.class)
                .hasMessage("brokerType must not be null");

        assertThatThrownBy(() -> new MessageChannel(
                "domain-event",
                MessageBrokerType.ROCKETMQ,
                null,
                new MessageDestination(Map.of())
        )).isInstanceOf(NullPointerException.class)
                .hasMessage("publishMode must not be null");

        assertThatThrownBy(() -> new MessageChannel(
                "domain-event",
                MessageBrokerType.ROCKETMQ,
                MessagePublishMode.DIRECT,
                null
        )).isInstanceOf(NullPointerException.class)
                .hasMessage("destination must not be null");
    }

    @Test
    void messageDestinationRequireRejectsMissingAndBlankValues() {
        MessageDestination destination = new MessageDestination(Map.of(
                "blank", "   "
        ));

        assertThatThrownBy(() -> destination.require("missing"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("missing message destination key missing");
        assertThatThrownBy(() -> destination.require("blank"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("missing message destination key blank");
    }

    @Test
    void messageEnvelopeRejectsMissingTenantAndSourceApp() {
        assertThatThrownBy(() -> new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1",
                "domain-event",
                "event-1:listener",
                MessageBrokerType.ROCKETMQ,
                null,
                1L,
                "trace-1",
                Map.of(),
                "{}",
                Instant.parse("2026-07-23T00:00:00Z"),
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L))).isInstanceOf(NullPointerException.class)
                .hasMessage("tenantId must not be null");

        assertThatThrownBy(() -> new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "msg-1",
                "domain-event",
                "event-1:listener",
                MessageBrokerType.ROCKETMQ,
                2L,
                null,
                "trace-1",
                Map.of(),
                "{}",
                Instant.parse("2026-07-23T00:00:00Z"),
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L))).isInstanceOf(NullPointerException.class)
                .hasMessage("sourceAppId must not be null for APP execution");
    }
}
