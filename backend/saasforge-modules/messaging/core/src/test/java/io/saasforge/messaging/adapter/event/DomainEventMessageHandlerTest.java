package io.saasforge.messaging.adapter.event;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DomainEventMessageHandlerTest {

    private final ObjectMapper objectMapper = eventObjectMapper();
    private final RecordingListener mqListener = new RecordingListener("payment-notification", EventDispatchMode.MQ_ASYNC);
    private final RecordingListener syncListener = new RecordingListener("sync-listener", EventDispatchMode.SYNC_IN_TX);
    private final DomainEventMessageHandler handler = new DomainEventMessageHandler(
            List.of(mqListener, syncListener), objectMapper
    );

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @Test
    void dispatchesOnlyToTargetMqAsyncListener() throws Exception {
        handler.handle(messageEnvelopeFor("payment-notification"));

        assertThat(mqListener.received).hasSize(1);
        assertThat(mqListener.receivedTraceIds).containsExactly("trace-1");
        assertThat(syncListener.received).isEmpty();
    }

    @Test
    void rejectsTargetListenerThatIsNotMqAsync() throws Exception {
        assertThatThrownBy(() -> handler.handle(messageEnvelopeFor("sync-listener")))
                .isInstanceOf(MessageException.class)
                .hasMessageContaining("MQ_ASYNC");
    }

    @Test
    void rejectsCrossAppAndCrossTenantPayloadEnvelopes() throws Exception {
        String payload = objectMapper.writeValueAsString(new EventMessagingPayload("payment-notification", eventEnvelope()));
        for (MessageEnvelope message : List.of(
                new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "message-1",
                "domain-event",
                "event-1:payment-notification",
                MessageBrokerType.ROCKETMQ,
                2L,
                9L,
                "trace-1",
                Map.of(),
                payload,
                Instant.EPOCH,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,9L)),
                new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "message-1",
                "domain-event",
                "event-1:payment-notification",
                MessageBrokerType.ROCKETMQ,
                9L,
                1L,
                "trace-1",
                Map.of(),
                payload,
                Instant.EPOCH,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L)))) {
            assertThatThrownBy(() -> handler.handle(message)).isInstanceOf(MessageException.class);
        }
        assertThat(mqListener.received).isEmpty();
    }

    private MessageEnvelope messageEnvelopeFor(String listenerName) throws Exception {
        String payload = objectMapper.writeValueAsString(new EventMessagingPayload(listenerName, eventEnvelope()));
        return new MessageEnvelope(io.saasforge.security.ExecutionScope.APP,
                "message-1",
                "domain-event",
                "event-1:" + listenerName,
                MessageBrokerType.ROCKETMQ,
                2L,
                1L,
                "trace-1",
                Map.of(),
                payload,
                Instant.EPOCH,
                io.saasforge.messaging.core.MessagingTestTargets.reference(io.saasforge.security.ExecutionScope.APP,1L));
    }

    private static EventEnvelope eventEnvelope() {
        return new EventEnvelope(
                "event-1", "PaymentCompleted", 1, "payment", "payment-1", Instant.EPOCH,
                Map.of(), Map.of("executionScope", "APP", "tenantId", "2", "sourceAppId", "1", "traceId", "trace-1")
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

    private static final class RecordingListener implements DomainEventListener {
        private final String listenerName;
        private final EventDispatchMode dispatchMode;
        private final List<EventEnvelope> received = new ArrayList<>();
        private final List<String> receivedTraceIds = new ArrayList<>();

        private RecordingListener(String listenerName, EventDispatchMode dispatchMode) {
            this.listenerName = listenerName;
            this.dispatchMode = dispatchMode;
        }

        @Override
        public String listenerName() {
            return listenerName;
        }

        @Override
        public String eventType() {
            return "PaymentCompleted";
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return dispatchMode;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
            received.add(envelope);
            receivedTraceIds.add(TraceContext.currentTraceId());
        }
    }
}
