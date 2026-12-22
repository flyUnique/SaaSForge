package io.saasforge.messaging.adapter.event;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.event.catalog.DefaultEventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventDefinitionProvider;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.port.MessagePublisher;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MessagingOutboxEventPublisherTest {

    private final RecordingMessagePublisher messagePublisher = new RecordingMessagePublisher();
    private final MessagingOutboxEventPublisher publisher = new MessagingOutboxEventPublisher(
            messagePublisher, eventObjectMapper(), () -> new DefaultEventCatalog(List.of())
    );

    @Test
    void publishesMqAsyncEventWithTenantAndSourceAppContext() {
        publisher.enqueue("payment-notification", envelope(Map.of(
                "executionScope", "APP", "tenantId", "2", "sourceAppId", "1", "traceId", "trace-1"
        )));

        MessagePublishCommand command = messagePublisher.commands.getFirst();
        assertThat(messagePublisher.afterCommitCommands).isEmpty();
        assertThat(command.channelCode()).isEqualTo("domain-event");
        assertThat(command.messageKey()).isEqualTo("event-1:payment-notification");
        assertThat(command.tenantId()).isEqualTo(2L);
        assertThat(command.sourceAppId()).isEqualTo(1L);
        assertThat(command.traceId()).isEqualTo("trace-1");
        assertThat(command.headers()).containsEntry("eventType", "PaymentCompleted")
                .containsEntry("schemaVersion", "1")
                .containsEntry("aggregateType", "payment")
                .containsEntry("aggregateId", "payment-1")
                .containsEntry("listenerName", "payment-notification");
        assertThat(command.payload()).contains("\"listenerName\":\"payment-notification\"");
    }

    @Test
    void publishesCommittedMqAsyncEventThroughPostCommitPublisherPath() {
        publisher.enqueueAfterCommit("payment-notification", envelope(Map.of(
                "executionScope", "APP", "tenantId", "2", "sourceAppId", "1", "traceId", "trace-1"
        )));

        assertThat(messagePublisher.commands).isEmpty();
        assertThat(messagePublisher.afterCommitCommands).singleElement()
                .satisfies(command -> assertThat(command.channelCode()).isEqualTo("domain-event"));
    }

    @Test
    void rejectsEventWithoutSourceAppContext() {
        assertThatThrownBy(() -> publisher.enqueue("payment-notification", envelope(Map.of("executionScope", "APP", "tenantId", "2", "traceId", "trace-1"))))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("sourceAppId");
    }

    @Test
    void rejectsSensitivePayloadFieldsDeclaredByEventCatalog() {
        MessagingOutboxEventPublisher catalogAwarePublisher = new MessagingOutboxEventPublisher(
                messagePublisher, eventObjectMapper(), () -> new DefaultEventCatalog(List.of(new SensitiveEventProvider()))
        );

        assertThatThrownBy(() -> catalogAwarePublisher.enqueue(
                        "payment-notification",
                        envelope(
                                "payment.completed",
                                Map.of("identityNumber", "A1234567"),
                                Map.of("executionScope", "APP", "tenantId", "2", "sourceAppId", "1", "traceId", "trace-1")
                )
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sensitive")
                .hasMessageContaining("identityNumber");
        assertThat(messagePublisher.commands).isEmpty();
    }

    @Test
    void publishesPlatformEventWithoutSourceAppAndRejectsOldUnscopedEvents() {
        publisher.enqueue("platform-listener", envelope(Map.of("executionScope", "PLATFORM", "tenantId", "1", "traceId", "trace-1")));
        assertThat(messagePublisher.commands).singleElement().satisfies(command -> {
            assertThat(command.executionScope()).isEqualTo(io.saasforge.security.ExecutionScope.PLATFORM);
            assertThat(command.sourceAppId()).isNull();
        });
        assertThatThrownBy(() -> publisher.enqueue("platform-listener", envelope(Map.of("tenantId", "1", "traceId", "trace-1"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("executionScope");
    }

    private static EventEnvelope envelope(Map<String, String> context) {
        return envelope("PaymentCompleted", Map.of(), context);
    }

    private static EventEnvelope envelope(String eventType, Map<String, Object> payload, Map<String, String> context) {
        return new EventEnvelope(
                "event-1", eventType, 1, "payment", "payment-1", Instant.EPOCH, payload, context
        );
    }

    private static ObjectMapper eventObjectMapper() {
        return tools.jackson.databind.json.JsonMapper.builder().addModule(new SimpleModule()
                .addSerializer(Instant.class, ToStringSerializer.instance)
                .addDeserializer(Instant.class, new InstantDeserializer())).build();
    }

    private static final class InstantDeserializer extends tools.jackson.databind.deser.std.StdDeserializer<Instant> {

        private InstantDeserializer() {
            super(Instant.class);
        }

        @Override
        public Instant deserialize(
                tools.jackson.core.JsonParser parser,
                tools.jackson.databind.DeserializationContext context
        ) {
            return Instant.parse(parser.getValueAsString());
        }
    }

    private static final class RecordingMessagePublisher implements MessagePublisher {
        private final List<MessagePublishCommand> commands = new ArrayList<>();
        private final List<MessagePublishCommand> afterCommitCommands = new ArrayList<>();

        @Override
        public io.saasforge.messaging.core.MessageEnvelope publish(MessagePublishCommand command) {
            commands.add(command);
            return null;
        }

        @Override
        public io.saasforge.messaging.core.MessageEnvelope publishAfterCommit(MessagePublishCommand command) {
            afterCommitCommands.add(command);
            return null;
        }
    }

    private static final class SensitiveEventProvider implements EventDefinitionProvider {

        @Override
        public String sourceModule() {
            return "payment";
        }

        @Override
        public String providerId() {
            return "payment-test";
        }

        @Override
        public Collection<EventDefinition> definitions() {
            return List.of(new EventDefinition(
                    "payment.completed",
                    "Payment completed",
                    "Payment completed",
                    "payment",
                    "payment",
                    1,
                    true,
                    Map.of(
                            "identityNumber",
                            new EventFieldDefinition(
                                    "identityNumber", EventFieldType.STRING, false, false, false, true, "Identity number"
                            )
                    )
            ));
        }
    }
}
