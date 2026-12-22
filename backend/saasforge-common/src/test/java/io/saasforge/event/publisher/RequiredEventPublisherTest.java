package io.saasforge.event.publisher;

import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class RequiredEventPublisherTest {
    private static final DomainEvent EVENT = new DomainEvent() {
        public String eventType() { return "test.required"; }
        public String aggregateType() { return "test"; }
        public String aggregateId() { return "1"; }
        public Map<String, Object> payload() { return Map.of("status", "READY"); }
    };

    @Test
    void requiredOutboxFailurePropagatesEvenWhenFailureHandlerSwallows() {
        var publisher = publisher(EventDispatchMode.MQ_ASYNC, true);
        assertThatThrownBy(() -> publisher.publishRequired(EVENT, EventContext.empty()))
                .isInstanceOf(IllegalStateException.class).hasMessage("outbox unavailable");
        assertThatCode(() -> publisher.publish(EVENT, EventContext.empty())).doesNotThrowAnyException();
    }

    @Test
    void requiredAsyncJobEnqueueFailurePropagates() {
        var publisher = publisher(EventDispatchMode.ASYNC_JOB, true);
        assertThatThrownBy(() -> publisher.publishRequired(EVENT, EventContext.empty()))
                .isInstanceOf(IllegalStateException.class).hasMessage("dispatcher unavailable");
    }

    @Test
    void successfulRequiredPublicationUsesSameEnvelopeContract() {
        var publisher = publisher(EventDispatchMode.MQ_ASYNC, false);
        var required = publisher.publishRequired(EVENT, EventContext.of("sourceAppId", "10"));
        assertThat(required.eventId()).isEqualTo("event-1");
        assertThat(required.eventType()).isEqualTo("test.required");
        assertThat(required.payload()).containsEntry("status", "READY");
        assertThat(required.context()).containsEntry("sourceAppId", "10");
        assertThat(required).isEqualTo(publisher.publish(EVENT, EventContext.of("sourceAppId", "10")));
    }

    @Test
    void alternativePublishersMustExplicitlyImplementDurability() {
        EventPublisher custom = (event, context) -> null;
        assertThatThrownBy(() -> custom.publishRequired(EVENT, EventContext.empty()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static DefaultEventPublisher publisher(EventDispatchMode mode, boolean failing) {
        DomainEventListener listener = new DomainEventListener() {
            public String listenerName() { return "test-required"; }
            public String eventType() { return EVENT.eventType(); }
            public EventDispatchMode dispatchMode() { return mode; }
            public void onEvent(EventEnvelope envelope) {}
        };
        return new DefaultEventPublisher(List.of(listener), (name, event) -> {
            if (failing) { throw new IllegalStateException("dispatcher unavailable"); }
        }, new OutboxEventPublisher() {
            public void enqueue(String name, EventEnvelope event) {
                if (failing) { throw new IllegalStateException("outbox unavailable"); }
            }
            public void enqueueRequired(String name, EventEnvelope event) { enqueue(name, event); }
        }, () -> "event-1", Clock.fixed(Instant.parse("2026-10-23T00:00:00Z"), ZoneOffset.UTC),
                (name, dispatchMode, event, failure) -> {});
    }
}
