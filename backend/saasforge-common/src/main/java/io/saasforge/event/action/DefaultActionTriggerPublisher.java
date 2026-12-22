package io.saasforge.event.action;

import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.catalog.EventFieldType;
import io.saasforge.event.metrics.EventMetrics;
import io.saasforge.event.model.EventContext;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.security.TraceContext;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class DefaultActionTriggerPublisher implements ActionTriggerPublisher {

    private static final Logger LOGGER = Logger.getLogger(DefaultActionTriggerPublisher.class.getName());

    private final ActionCatalog catalog;
    private final Map<String, List<RegisteredActionTriggerListener>> exactListeners;
    private final List<RegisteredActionTriggerListener> wildcardListeners;
    private final Supplier<String> triggerIdSupplier;
    private final Clock clock;
    private final EventMetrics eventMetrics;

    public DefaultActionTriggerPublisher(
            ActionCatalog catalog,
            List<ActionTriggerListener> listeners,
            Supplier<String> triggerIdSupplier,
            Clock clock
    ) {
        this(catalog, listeners, triggerIdSupplier, clock, EventMetrics.noop());
    }

    public DefaultActionTriggerPublisher(
            ActionCatalog catalog,
            List<ActionTriggerListener> listeners,
            Supplier<String> triggerIdSupplier,
            Clock clock,
            EventMetrics eventMetrics
    ) {
        this.catalog = Objects.requireNonNull(catalog, "catalog must not be null");
        List<ActionTriggerListener> registeredListeners = List.copyOf(
                Objects.requireNonNull(listeners, "listeners must not be null")
        );
        Map<String, List<RegisteredActionTriggerListener>> exactListeners = new LinkedHashMap<>();
        List<RegisteredActionTriggerListener> wildcardListeners = new ArrayList<>();
        for (ActionTriggerListener listener : registeredListeners) {
            String listenerName = requireText(listener.listenerName(), "listenerName");
            String actionCode = listener.actionCode();
            if (actionCode == null || (!ActionTriggerListener.WILDCARD_ACTION_CODE.equals(actionCode)
                    && !actionCode.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+"))) {
                throw new IllegalArgumentException("invalid actionCode: " + actionCode);
            }
            RegisteredActionTriggerListener registeredListener = new RegisteredActionTriggerListener(
                    listenerName,
                    actionCode,
                    listener
            );
            if (ActionTriggerListener.WILDCARD_ACTION_CODE.equals(actionCode)) {
                wildcardListeners.add(registeredListener);
            } else {
                exactListeners.computeIfAbsent(actionCode, ignored -> new ArrayList<>()).add(registeredListener);
            }
        }
        Map<String, List<RegisteredActionTriggerListener>> immutableExactListeners = new LinkedHashMap<>();
        exactListeners.forEach((actionCode, indexedListeners) ->
                immutableExactListeners.put(actionCode, List.copyOf(indexedListeners))
        );
        this.exactListeners = Collections.unmodifiableMap(immutableExactListeners);
        this.wildcardListeners = List.copyOf(wildcardListeners);
        this.triggerIdSupplier = Objects.requireNonNull(triggerIdSupplier, "triggerIdSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.eventMetrics = Objects.requireNonNull(eventMetrics, "eventMetrics must not be null");
    }

    @Override
    public ActionTriggerEnvelope publishSucceeded(
            String actionCode,
            int schemaVersion,
            String bizType,
            String bizId,
            Map<String, Object> payload,
            EventContext context
    ) {
        Objects.requireNonNull(payload, "payload must not be null");
        Objects.requireNonNull(context, "context must not be null");
        ActionDefinition definition = catalog.find(actionCode, ActionOutcome.SUCCEEDED, schemaVersion)
                .orElseThrow(() -> new IllegalArgumentException(
                        "unregistered action: actionCode=" + actionCode
                                + ", outcome=" + ActionOutcome.SUCCEEDED
                                + ", schemaVersion=" + schemaVersion
                ));
        validatePayload(definition, payload);

        Map<String, String> triggerContext = new LinkedHashMap<>(context.values());
        triggerContext.put("traceId", TraceContext.currentTraceId());
        ActionTriggerEnvelope envelope = new ActionTriggerEnvelope(
                triggerIdSupplier.get(),
                actionCode,
                ActionOutcome.SUCCEEDED,
                schemaVersion,
                bizType,
                bizId,
                clock.instant(),
                payload,
                triggerContext
        );

        Runnable dispatch = () -> listenersFor(actionCode)
                .forEach(listener -> safeDispatch(listener, envelope));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatch.run();
                }
            });
        } else {
            dispatch.run();
        }
        return envelope;
    }

    private void validatePayload(ActionDefinition definition, Map<String, Object> payload) {
        for (String fieldName : payload.keySet()) {
            if (!definition.fields().containsKey(fieldName)) {
                throw new IllegalArgumentException("unknown payload field: " + fieldName);
            }
        }
        for (EventFieldDefinition field : definition.fields().values()) {
            boolean present = payload.containsKey(field.fieldName());
            Object value = payload.get(field.fieldName());
            if (field.required() && (!present || value == null)) {
                throw new IllegalArgumentException("required payload field is missing: " + field.fieldName());
            }
            if (!present) {
                continue;
            }
            if (field.sensitive()) {
                throw new IllegalArgumentException("sensitive payload field is not allowed: " + field.fieldName());
            }
            if (!matchesType(field.fieldType(), value)) {
                throw new IllegalArgumentException(
                        "payload field type mismatch: field=" + field.fieldName()
                                + ", expected=" + field.fieldType()
                );
            }
        }
    }

    private boolean matchesType(EventFieldType fieldType, Object value) {
        if (value == null) {
            return false;
        }
        return switch (fieldType) {
            case STRING, ENUM -> value instanceof String;
            case LONG_ID -> value instanceof Long;
            case DECIMAL -> value instanceof BigDecimal;
            case BOOLEAN -> value instanceof Boolean;
            case DATE -> value instanceof LocalDate;
            case DATETIME -> value instanceof Instant;
        };
    }

    private List<RegisteredActionTriggerListener> listenersFor(String actionCode) {
        List<RegisteredActionTriggerListener> selected = new ArrayList<>(
                exactListeners.getOrDefault(actionCode, List.of())
        );
        selected.addAll(wildcardListeners);
        return selected;
    }

    private void safeDispatch(RegisteredActionTriggerListener listener, ActionTriggerEnvelope envelope) {
        Instant startedAt = clock.instant();
        try {
            TraceContext.runWithTraceId(
                    envelope.context().get("traceId"),
                    () -> listener.listener().onAction(envelope)
            );
            recordListener(listener, envelope, "success", startedAt);
        } catch (Exception exception) {
            recordListener(listener, envelope, "failure", startedAt);
            LOGGER.log(
                    Level.WARNING,
                    () -> "action trigger dispatch failed: listener=" + listener.listenerName()
                            + ", actionCode=" + envelope.actionCode()
                            + ", cause=" + exception.getClass().getSimpleName()
            );
        }
    }

    private void recordListener(
            RegisteredActionTriggerListener listener,
            ActionTriggerEnvelope envelope,
            String outcome,
            Instant startedAt
    ) {
        eventMetrics.recordListener(
                envelope.actionCode(),
                listener.listenerName(),
                EventDispatchMode.SYNC_AFTER_COMMIT,
                outcome,
                Duration.between(startedAt, clock.instant())
        );
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value;
    }

    private record RegisteredActionTriggerListener(
            String listenerName,
            String actionCode,
            ActionTriggerListener listener
    ) {
    }
}
