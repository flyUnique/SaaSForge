package io.saasforge.event.publisher;

import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.model.DomainEvent;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.AsyncEventDispatcher;
import io.saasforge.event.port.EventDispatchFailureHandler;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.security.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class DefaultEventPublisher implements EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(DefaultEventPublisher.class);

    private final Map<String, List<DomainEventListener>> exactListeners;
    private final List<DomainEventListener> wildcardListeners;
    private final AsyncEventDispatcher asyncEventDispatcher;
    private final OutboxEventPublisher outboxEventPublisher;
    private final Supplier<String> eventIdSupplier;
    private final Clock clock;
    private final EventDispatchFailureHandler failureHandler;
    private final EventMetrics eventMetrics;

    public DefaultEventPublisher(
            List<DomainEventListener> listeners,
            AsyncEventDispatcher asyncEventDispatcher,
            OutboxEventPublisher outboxEventPublisher,
            Supplier<String> eventIdSupplier,
            Clock clock
    ) {
        this(listeners, asyncEventDispatcher, outboxEventPublisher, eventIdSupplier, clock, EventDispatchFailureHandler.noop());
    }

    public DefaultEventPublisher(
            List<DomainEventListener> listeners,
            AsyncEventDispatcher asyncEventDispatcher,
            OutboxEventPublisher outboxEventPublisher,
            Supplier<String> eventIdSupplier,
            Clock clock,
            EventDispatchFailureHandler failureHandler
    ) {
        this(
                listeners,
                asyncEventDispatcher,
                outboxEventPublisher,
                eventIdSupplier,
                clock,
                failureHandler,
                EventMetrics.noop()
        );
    }

    public DefaultEventPublisher(
            List<DomainEventListener> listeners,
            AsyncEventDispatcher asyncEventDispatcher,
            OutboxEventPublisher outboxEventPublisher,
            Supplier<String> eventIdSupplier,
            Clock clock,
            EventDispatchFailureHandler failureHandler,
            EventMetrics eventMetrics
    ) {
        List<DomainEventListener> registeredListeners = List.copyOf(
                Objects.requireNonNull(listeners, "listeners must not be null")
        );
        Map<String, List<DomainEventListener>> exactListeners = new LinkedHashMap<>();
        List<DomainEventListener> wildcardListeners = new ArrayList<>();
        for (DomainEventListener listener : registeredListeners) {
            String eventType = listener.eventType();
            if (DomainEventListener.WILDCARD_EVENT_TYPE.equals(eventType)) {
                wildcardListeners.add(listener);
            } else {
                exactListeners.computeIfAbsent(eventType, ignored -> new ArrayList<>()).add(listener);
            }
        }
        Map<String, List<DomainEventListener>> immutableExactListeners = new LinkedHashMap<>();
        exactListeners.forEach((eventType, indexedListeners) ->
                immutableExactListeners.put(eventType, List.copyOf(indexedListeners))
        );
        this.exactListeners = Collections.unmodifiableMap(immutableExactListeners);
        this.wildcardListeners = List.copyOf(wildcardListeners);
        this.asyncEventDispatcher = Objects.requireNonNull(asyncEventDispatcher, "asyncEventDispatcher must not be null");
        this.outboxEventPublisher = Objects.requireNonNull(outboxEventPublisher, "outboxEventPublisher must not be null");
        this.eventIdSupplier = Objects.requireNonNull(eventIdSupplier, "eventIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler must not be null");
        this.eventMetrics = Objects.requireNonNull(eventMetrics, "eventMetrics must not be null");
    }

    @Override
    public EventEnvelope publish(DomainEvent event, EventContext context) {
        return publish(event, context, false, false);
    }

    @Override
    public EventEnvelope publishAfterCommit(DomainEvent event, EventContext context) {
        return publish(event, context, true, false);
    }

    @Override
    public EventEnvelope publishRequired(DomainEvent event, EventContext context) {
        return publish(event, context, false, true);
    }

    private EventEnvelope publish(DomainEvent event, EventContext context, boolean committed, boolean required) {
        Objects.requireNonNull(event, "event must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Map<String, String> eventContext = new LinkedHashMap<>(context.values());
        eventContext.put("traceId", TraceContext.currentTraceId());

        EventEnvelope envelope = new EventEnvelope(
                eventIdSupplier.get(),
                event.eventType(),
                event.schemaVersion(),
                event.aggregateType(),
                event.aggregateId(),
                clock.instant(),
                event.payload(),
                eventContext
        );

        List<DomainEventListener> listeners = listenersFor(envelope.eventType());
        log.info(
                "eventPublished eventId={} eventType={} aggregateType={} aggregateId={} schemaVersion={} "
                        + "listenerCount={} traceId={}",
                envelope.eventId(),
                envelope.eventType(),
                envelope.aggregateType(),
                envelope.aggregateId(),
                envelope.schemaVersion(),
                listeners.size(),
                envelope.context().get("traceId")
        );
        listeners.forEach(listener -> dispatch(listener, envelope, committed, required));

        return envelope;
    }

    private List<DomainEventListener> listenersFor(String eventType) {
        List<DomainEventListener> selected = new ArrayList<>(exactListeners.getOrDefault(eventType, List.of()));
        selected.addAll(wildcardListeners);
        return selected;
    }

    private void dispatch(DomainEventListener listener, EventEnvelope envelope, boolean committed, boolean required) {
        eventMetrics.recordPublished(envelope.eventType(), listener.dispatchMode());
        switch (listener.dispatchMode()) {
            case SYNC_IN_TX -> dispatchSyncInTx(listener, envelope);
            case SYNC_AFTER_COMMIT -> {
                if (committed) {
                    safeDispatch(listener, envelope, () -> listener.onEvent(envelope));
                } else {
                    dispatchAfterCommit(listener, envelope);
                }
            }
            case ASYNC_JOB -> dispatchAsyncIntent(listener, envelope,
                    () -> asyncEventDispatcher.dispatch(listener.listenerName(), envelope), required);
            case MQ_ASYNC -> dispatchAsyncIntent(listener, envelope,
                    () -> {
                        if (required) {
                            outboxEventPublisher.enqueueRequired(listener.listenerName(), envelope);
                        } else {
                            dispatchMq(listener, envelope, committed);
                        }
                    }, required);
        }
    }

    private void dispatchAsyncIntent(DomainEventListener listener, EventEnvelope envelope, Runnable action, boolean required) {
        if (!required) {
            safeDispatch(listener, envelope, action);
            return;
        }
        Instant startedAt = clock.instant();
        try {
            runWithEnvelopeTrace(envelope, action);
            recordListener(listener, envelope, "success", startedAt);
        } catch (RuntimeException failure) {
            recordListener(listener, envelope, "failure", startedAt);
            throw failure;
        }
    }

    private void dispatchSyncInTx(DomainEventListener listener, EventEnvelope envelope) {
        Instant startedAt = clock.instant();
        try {
            runWithEnvelopeTrace(envelope, () -> listener.onEvent(envelope));
            recordListener(listener, envelope, "success", startedAt);
        } catch (Exception ex) {
            recordListener(listener, envelope, "failure", startedAt);
            throw ex;
        }
    }

    private void dispatchMq(DomainEventListener listener, EventEnvelope envelope, boolean committed) {
        if (committed) {
            outboxEventPublisher.enqueueAfterCommit(listener.listenerName(), envelope);
            return;
        }
        outboxEventPublisher.enqueue(listener.listenerName(), envelope);
    }

    private void dispatchAfterCommit(DomainEventListener listener, EventEnvelope envelope) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            safeDispatch(listener, envelope, () -> listener.onEvent(envelope));
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                safeDispatch(listener, envelope, () -> listener.onEvent(envelope));
            }
        });
    }

    private void safeDispatch(DomainEventListener listener, EventEnvelope envelope, Runnable action) {
        Instant startedAt = clock.instant();
        try {
            runWithEnvelopeTrace(envelope, action);
            recordListener(listener, envelope, "success", startedAt);
        } catch (Exception ex) {
            recordListener(listener, envelope, "failure", startedAt);
            runWithEnvelopeTrace(
                    envelope,
                    () -> failureHandler.handle(listener.listenerName(), listener.dispatchMode(), envelope, ex)
            );
        }
    }

    private void recordListener(
            DomainEventListener listener,
            EventEnvelope envelope,
            String outcome,
            Instant startedAt
    ) {
        Duration duration = Duration.between(startedAt, clock.instant());
        eventMetrics.recordListener(
                envelope.eventType(),
                listener.listenerName(),
                listener.dispatchMode(),
                outcome,
                duration
        );
        if ("failure".equals(outcome)) {
            log.warn(
                    "eventListener eventId={} eventType={} listenerName={} dispatchMode={} outcome={} "
                            + "durationMs={} traceId={}",
                    envelope.eventId(),
                    envelope.eventType(),
                    listener.listenerName(),
                    listener.dispatchMode(),
                    outcome,
                    duration.toMillis(),
                    envelope.context().get("traceId")
            );
            return;
        }
        log.info(
                "eventListener eventId={} eventType={} listenerName={} dispatchMode={} outcome={} "
                        + "durationMs={} traceId={}",
                envelope.eventId(),
                envelope.eventType(),
                listener.listenerName(),
                listener.dispatchMode(),
                outcome,
                duration.toMillis(),
                envelope.context().get("traceId")
        );
    }

    private void runWithEnvelopeTrace(EventEnvelope envelope, Runnable action) {
        TraceContext.runWithTraceId(envelope.context().get("traceId"), action);
    }
}
