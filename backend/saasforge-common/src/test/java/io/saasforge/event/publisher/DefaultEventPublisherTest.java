package io.saasforge.event.publisher;

import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.AsyncEventDispatcher;
import io.saasforge.event.port.EventDispatchFailureHandler;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.security.TraceContext;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@ExtendWith(OutputCaptureExtension.class)
class DefaultEventPublisherTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-06T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void copiesSchemaVersionIntoEnvelope() {
        EventEnvelope envelope = publisher(
                List.of(),
                new RecordingAsyncEventDispatcher(),
                new RecordingOutboxEventPublisher()
        ).publish(new SampleVersionedEvent(2), EventContext.empty());

        assertThat(envelope.schemaVersion()).isEqualTo(2);
    }

    @Test
    void resolvesDeclarationsOnlyWhileBuildingIndex() {
        CountingListener exact = new CountingListener("payment.succeeded");
        CountingListener wildcard = new CountingListener(DomainEventListener.WILDCARD_EVENT_TYPE);
        DefaultEventPublisher publisher = publisher(
                List.of(exact, wildcard),
                new RecordingAsyncEventDispatcher(),
                new RecordingOutboxEventPublisher()
        );
        int exactCalls = exact.eventTypeCalls();
        int wildcardCalls = wildcard.eventTypeCalls();

        publisher.publish(new SampleVersionedEvent(1), EventContext.empty());
        publisher.publish(new SampleVersionedEvent(1), EventContext.empty());

        assertThat(exact.eventTypeCalls()).isEqualTo(exactCalls);
        assertThat(wildcard.eventTypeCalls()).isEqualTo(wildcardCalls);
        assertThat(exact.received()).hasSize(2);
        assertThat(wildcard.received()).hasSize(2);
    }

    @Test
    void dispatchesSyncInTransactionListenersImmediately() {
        RecordingListener listener = new RecordingListener("order-audit", "OrderPaid", EventDispatchMode.SYNC_IN_TX);
        DefaultEventPublisher publisher = publisher(List.of(listener), new RecordingAsyncEventDispatcher(), new RecordingOutboxEventPublisher());

        TraceContext.setTraceId("11111111111111111111111111111111");
        EventEnvelope envelope;
        try {
            envelope = publisher.publish(orderPaidEvent(), EventContext.of("tenantId", "tenant-platform"));
        } finally {
            TraceContext.clear();
        }

        assertThat(listener.received).containsExactly(envelope);
        assertThat(listener.receivedTraceIds).containsExactly("11111111111111111111111111111111");
        assertThat(envelope.eventId()).isEqualTo("event-1");
        assertThat(envelope.eventType()).isEqualTo("OrderPaid");
        assertThat(envelope.aggregateType()).isEqualTo("order");
        assertThat(envelope.aggregateId()).isEqualTo("order-1001");
        assertThat(envelope.context())
                .containsEntry("tenantId", "tenant-platform")
                .containsEntry("traceId", "11111111111111111111111111111111");
    }

    @Test
    void dispatchesAfterCommitListenersOnlyAfterTransactionCommit() {
        RecordingListener listener = new RecordingListener("notify-customer", "OrderPaid", EventDispatchMode.SYNC_AFTER_COMMIT);
        DefaultEventPublisher publisher = publisher(List.of(listener), new RecordingAsyncEventDispatcher(), new RecordingOutboxEventPublisher());

        TransactionSynchronizationManager.initSynchronization();
        try {
            TraceContext.setTraceId("22222222222222222222222222222222");
            EventEnvelope envelope;
            try {
                envelope = publisher.publish(orderPaidEvent(), EventContext.empty());
            } finally {
                TraceContext.clear();
            }

            assertThat(listener.received).isEmpty();

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(listener.received).containsExactly(envelope);
            assertThat(listener.receivedTraceIds).containsExactly("22222222222222222222222222222222");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void dispatchesAfterCommitListenersWhenPublishedInsideAnAfterCommitCallback() {
        RecordingListener listener = new RecordingListener("notify-customer", "OrderPaid", EventDispatchMode.SYNC_AFTER_COMMIT);
        DefaultEventPublisher publisher = publisher(List.of(listener), new RecordingAsyncEventDispatcher(), new RecordingOutboxEventPublisher());
        List<EventEnvelope> published = new ArrayList<>();

        TransactionSynchronizationManager.initSynchronization();
        try {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    published.add(publisher.publishAfterCommit(orderPaidEvent(), EventContext.empty()));
                }
            });

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(listener.received).containsExactly(published.getFirst());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void routesAsyncJobAndMqListenersThroughPortsWithoutCallingListenerInline() {
        RecordingListener asyncListener = new RecordingListener("async-report", "OrderPaid", EventDispatchMode.ASYNC_JOB);
        RecordingListener mqListener = new RecordingListener("mq-integration", "OrderPaid", EventDispatchMode.MQ_ASYNC);
        RecordingAsyncEventDispatcher asyncDispatcher = new RecordingAsyncEventDispatcher();
        RecordingOutboxEventPublisher outboxPublisher = new RecordingOutboxEventPublisher();
        DefaultEventPublisher publisher = publisher(List.of(asyncListener, mqListener), asyncDispatcher, outboxPublisher);

        TraceContext.setTraceId("33333333333333333333333333333333");
        EventEnvelope envelope;
        try {
            envelope = publisher.publish(orderPaidEvent(), EventContext.empty());
        } finally {
            TraceContext.clear();
        }

        assertThat(asyncListener.received).isEmpty();
        assertThat(mqListener.received).isEmpty();
        assertThat(asyncDispatcher.submitted).containsExactly(new SubmittedEvent("async-report", envelope));
        assertThat(outboxPublisher.enqueued).containsExactly(new SubmittedEvent("mq-integration", envelope));
        assertThat(outboxPublisher.enqueuedAfterCommit).isEmpty();
    }

    @Test
    void routesMqListenerThroughCommittedOutboxPortWhenEventIsAlreadyCommitted() {
        RecordingListener mqListener = new RecordingListener("mq-integration", "OrderPaid", EventDispatchMode.MQ_ASYNC);
        RecordingOutboxEventPublisher outboxPublisher = new RecordingOutboxEventPublisher();
        DefaultEventPublisher publisher = publisher(List.of(mqListener), new RecordingAsyncEventDispatcher(), outboxPublisher);

        EventEnvelope envelope = publisher.publishAfterCommit(orderPaidEvent(), EventContext.empty());

        assertThat(outboxPublisher.enqueued).isEmpty();
        assertThat(outboxPublisher.enqueuedAfterCommit).containsExactly(new SubmittedEvent("mq-integration", envelope));
    }

    @Test
    void syncInTransactionListenerFailureBubblesToPublisher() {
        RecordingListener listener = new RecordingListener("broken-listener", "OrderPaid", EventDispatchMode.SYNC_IN_TX, true);
        DefaultEventPublisher publisher = publisher(List.of(listener), new RecordingAsyncEventDispatcher(), new RecordingOutboxEventPublisher());

        assertThatThrownBy(() -> publisher.publish(orderPaidEvent(), EventContext.empty()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("listener failed");
    }

    @Test
    void asyncAndMqDispatchFailuresAreReportedWithoutBubblingToPublisher() {
        RecordingListener asyncListener = new RecordingListener("async-report", "OrderPaid", EventDispatchMode.ASYNC_JOB);
        RecordingListener mqListener = new RecordingListener("mq-integration", "OrderPaid", EventDispatchMode.MQ_ASYNC);
        RecordingEventDispatchFailureHandler failureHandler = new RecordingEventDispatchFailureHandler();
        RecordingEventMetrics metrics = new RecordingEventMetrics();
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(asyncListener, mqListener),
                new FailingAsyncEventDispatcher(),
                new FailingOutboxEventPublisher(),
                () -> "event-1",
                clock,
                failureHandler,
                metrics
        );

        EventEnvelope envelope = publisher.publish(orderPaidEvent(), EventContext.empty());

        assertThat(failureHandler.failures)
                .extracting(DispatchFailure::listenerName, DispatchFailure::dispatchMode, failure -> failure.envelope.eventId(), DispatchFailure::message)
                .containsExactly(
                        tuple("async-report", EventDispatchMode.ASYNC_JOB, envelope.eventId(), "async unavailable"),
                        tuple("mq-integration", EventDispatchMode.MQ_ASYNC, envelope.eventId(), "outbox unavailable")
                );
        assertThat(metrics.published).containsExactly("OrderPaid:ASYNC_JOB", "OrderPaid:MQ_ASYNC");
        assertThat(metrics.listenerOutcomes).containsExactly(
                "OrderPaid:async-report:ASYNC_JOB:failure",
                "OrderPaid:mq-integration:MQ_ASYNC:failure"
        );
    }

    @Test
    void recordsListenerMetricsForSuccessfulSyncDispatch() {
        RecordingListener listener = new RecordingListener("order-audit", "OrderPaid", EventDispatchMode.SYNC_IN_TX);
        RecordingEventMetrics metrics = new RecordingEventMetrics();
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(listener),
                new RecordingAsyncEventDispatcher(),
                new RecordingOutboxEventPublisher(),
                () -> "event-1",
                clock,
                EventDispatchFailureHandler.noop(),
                metrics
        );

        publisher.publish(orderPaidEvent(), EventContext.empty());

        assertThat(metrics.published).containsExactly("OrderPaid:SYNC_IN_TX");
        assertThat(metrics.listenerOutcomes).containsExactly("OrderPaid:order-audit:SYNC_IN_TX:success");
    }

    @Test
    void logsEventPublicationAndListenerOutcomeWithoutPayload(CapturedOutput output) {
        RecordingListener listener = new RecordingListener("order-audit", "OrderPaid", EventDispatchMode.SYNC_IN_TX);
        DefaultEventPublisher publisher = publisher(
                List.of(listener),
                new RecordingAsyncEventDispatcher(),
                new RecordingOutboxEventPublisher()
        );

        TraceContext.setTraceId("44444444444444444444444444444444");
        try {
            publisher.publish(orderPaidEvent(), EventContext.of("sensitive", "secret-token"));
        } finally {
            TraceContext.clear();
        }

        assertThat(output.getOut())
                .contains("eventPublished eventId=event-1 eventType=OrderPaid aggregateType=order aggregateId=order-1001")
                .contains("listenerCount=1")
                .contains("eventListener eventId=event-1 eventType=OrderPaid listenerName=order-audit dispatchMode=SYNC_IN_TX outcome=success")
                .contains("traceId=44444444444444444444444444444444")
                .doesNotContain("secret-token")
                .doesNotContain("amount");
    }

    @Test
    void afterCommitListenerFailureIsReportedWithoutEscapingCommitCallback() {
        RecordingListener listener = new RecordingListener("notify-customer", "OrderPaid", EventDispatchMode.SYNC_AFTER_COMMIT, true);
        RecordingEventDispatchFailureHandler failureHandler = new RecordingEventDispatchFailureHandler();
        DefaultEventPublisher publisher = new DefaultEventPublisher(
                List.of(listener),
                new RecordingAsyncEventDispatcher(),
                new RecordingOutboxEventPublisher(),
                () -> "event-1",
                clock,
                failureHandler
        );

        TransactionSynchronizationManager.initSynchronization();
        try {
            EventEnvelope envelope = publisher.publish(orderPaidEvent(), EventContext.empty());

            TransactionSynchronizationUtils.triggerAfterCommit();

            assertThat(failureHandler.failures)
                    .extracting(DispatchFailure::listenerName, DispatchFailure::dispatchMode, failure -> failure.envelope.eventId(), DispatchFailure::message)
                    .containsExactly(tuple("notify-customer", EventDispatchMode.SYNC_AFTER_COMMIT, envelope.eventId(), "listener failed"));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private DefaultEventPublisher publisher(
            List<DomainEventListener> listeners,
            RecordingAsyncEventDispatcher asyncDispatcher,
            RecordingOutboxEventPublisher outboxPublisher
    ) {
        return new DefaultEventPublisher(listeners, asyncDispatcher, outboxPublisher, () -> "event-1", clock);
    }

    private DomainEvent orderPaidEvent() {
        return new DomainEvent() {
            @Override
            public String eventType() {
                return "OrderPaid";
            }

            @Override
            public String aggregateType() {
                return "order";
            }

            @Override
            public String aggregateId() {
                return "order-1001";
            }

            @Override
            public Map<String, Object> payload() {
                return Map.of("amount", "1280.00");
            }
        };
    }

    private record SampleVersionedEvent(int schemaVersion) implements DomainEvent {

        @Override
        public String eventType() {
            return "payment.succeeded";
        }

        @Override
        public String aggregateType() {
            return "payment";
        }

        @Override
        public String aggregateId() {
            return "payment-1001";
        }

        @Override
        public Map<String, Object> payload() {
            return Map.of();
        }
    }

    private static final class CountingListener implements DomainEventListener {
        private final String eventType;
        private final List<EventEnvelope> received = new ArrayList<>();
        private int eventTypeCalls;

        private CountingListener(String eventType) {
            this.eventType = eventType;
        }

        @Override
        public String listenerName() {
            return "counting-" + eventType;
        }

        @Override
        public String eventType() {
            eventTypeCalls++;
            return eventType;
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return EventDispatchMode.SYNC_IN_TX;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
            received.add(envelope);
        }

        private int eventTypeCalls() {
            return eventTypeCalls;
        }

        private List<EventEnvelope> received() {
            return received;
        }
    }

    private static final class RecordingListener implements DomainEventListener {
        private final String listenerName;
        private final String eventType;
        private final EventDispatchMode dispatchMode;
        private final boolean fail;
        private final List<EventEnvelope> received = new ArrayList<>();
        private final List<String> receivedTraceIds = new ArrayList<>();

        private RecordingListener(String listenerName, String eventType, EventDispatchMode dispatchMode) {
            this(listenerName, eventType, dispatchMode, false);
        }

        private RecordingListener(String listenerName, String eventType, EventDispatchMode dispatchMode, boolean fail) {
            this.listenerName = listenerName;
            this.eventType = eventType;
            this.dispatchMode = dispatchMode;
            this.fail = fail;
        }

        @Override
        public String listenerName() {
            return listenerName;
        }

        @Override
        public String eventType() {
            return eventType;
        }

        @Override
        public EventDispatchMode dispatchMode() {
            return dispatchMode;
        }

        @Override
        public void onEvent(EventEnvelope envelope) {
            if (fail) {
                throw new IllegalStateException("listener failed");
            }
            received.add(envelope);
            receivedTraceIds.add(TraceContext.currentTraceId());
        }
    }

    private static final class RecordingAsyncEventDispatcher implements AsyncEventDispatcher {
        private final List<SubmittedEvent> submitted = new ArrayList<>();

        @Override
        public void dispatch(String listenerName, EventEnvelope envelope) {
            submitted.add(new SubmittedEvent(listenerName, envelope));
        }
    }

    private static final class RecordingOutboxEventPublisher implements OutboxEventPublisher {
        private final List<SubmittedEvent> enqueued = new ArrayList<>();
        private final List<SubmittedEvent> enqueuedAfterCommit = new ArrayList<>();

        @Override
        public void enqueue(String listenerName, EventEnvelope envelope) {
            enqueued.add(new SubmittedEvent(listenerName, envelope));
        }

        @Override
        public void enqueueAfterCommit(String listenerName, EventEnvelope envelope) {
            enqueuedAfterCommit.add(new SubmittedEvent(listenerName, envelope));
        }
    }

    private static final class FailingAsyncEventDispatcher implements AsyncEventDispatcher {
        @Override
        public void dispatch(String listenerName, EventEnvelope envelope) {
            throw new IllegalStateException("async unavailable");
        }
    }

    private static final class FailingOutboxEventPublisher implements OutboxEventPublisher {
        @Override
        public void enqueue(String listenerName, EventEnvelope envelope) {
            throw new IllegalStateException("outbox unavailable");
        }
    }

    private static final class RecordingEventDispatchFailureHandler implements EventDispatchFailureHandler {
        private final List<DispatchFailure> failures = new ArrayList<>();

        @Override
        public void handle(String listenerName, EventDispatchMode dispatchMode, EventEnvelope envelope, Exception exception) {
            failures.add(new DispatchFailure(listenerName, dispatchMode, envelope, exception.getMessage()));
        }
    }

    private static final class RecordingEventMetrics implements EventMetrics {
        private final List<String> published = new ArrayList<>();
        private final List<String> listenerOutcomes = new ArrayList<>();

        @Override
        public void recordPublished(String eventType, EventDispatchMode dispatchMode) {
            published.add(eventType + ":" + dispatchMode);
        }

        @Override
        public void recordListener(
                String eventType,
                String listenerName,
                EventDispatchMode dispatchMode,
                String outcome,
                Duration duration
        ) {
            listenerOutcomes.add(eventType + ":" + listenerName + ":" + dispatchMode + ":" + outcome);
        }
    }

    private record DispatchFailure(
            String listenerName,
            EventDispatchMode dispatchMode,
            EventEnvelope envelope,
            String message
    ) {
    }

    private record SubmittedEvent(String listenerName, EventEnvelope envelope) {
    }
}
