package io.saasforge.messaging.adapter.event;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.port.OutboxEventPublisher;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.port.MessagePublisher;

import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public final class MessagingOutboxEventPublisher implements OutboxEventPublisher {

    static final String CHANNEL_CODE = "domain-event";

    private final MessagePublisher messagePublisher;
    private final ObjectMapper objectMapper;
    private final Supplier<EventCatalog> eventCatalogSupplier;

    public MessagingOutboxEventPublisher(
            MessagePublisher messagePublisher,
            ObjectMapper objectMapper,
            Supplier<EventCatalog> eventCatalogSupplier
    ) {
        this.messagePublisher = Objects.requireNonNull(messagePublisher, "messagePublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.eventCatalogSupplier = Objects.requireNonNull(eventCatalogSupplier, "eventCatalogSupplier must not be null");
    }

    @Override
    public void enqueue(String listenerName, EventEnvelope envelope) {
        publish(listenerName, envelope, false, false);
    }

    @Override
    public void enqueueAfterCommit(String listenerName, EventEnvelope envelope) {
        publish(listenerName, envelope, true, false);
    }

    @Override
    public void enqueueRequired(String listenerName, EventEnvelope envelope) {
        publish(listenerName, envelope, false, true);
    }

    private void publish(String listenerName, EventEnvelope envelope, boolean committed, boolean required) {
        String effectiveListenerName = requireText(listenerName, "listenerName");
        EventEnvelope effectiveEnvelope = Objects.requireNonNull(envelope, "envelope must not be null");
        rejectSensitivePayload(effectiveEnvelope);
        var executionScope = io.saasforge.security.ExecutionScope.valueOf(contextText(effectiveEnvelope, "executionScope"));
        MessagePublishCommand command = new MessagePublishCommand(executionScope,
                CHANNEL_CODE,
                effectiveEnvelope.eventId() + ":" + effectiveListenerName,
                contextId(effectiveEnvelope, EventMessagingContextKeys.TENANT_ID),
                effectiveEnvelope.context().containsKey(EventMessagingContextKeys.SOURCE_APP_ID)
                        ? contextId(effectiveEnvelope, EventMessagingContextKeys.SOURCE_APP_ID) : null,
                contextText(effectiveEnvelope, EventMessagingContextKeys.TRACE_ID),
                headers(effectiveListenerName, effectiveEnvelope),
                serialize(effectiveListenerName, effectiveEnvelope),io.saasforge.messaging.core.MessageTargetSelector.defaultTarget());
        if (required) {
            messagePublisher.publishRequired(command);
            return;
        }
        if (committed) {
            messagePublisher.publishAfterCommit(command);
            return;
        }
        messagePublisher.publish(command);
    }

    private void rejectSensitivePayload(EventEnvelope envelope) {
        EventCatalog eventCatalog = eventCatalogSupplier.get();
        if (eventCatalog == null) {
            return;
        }
        eventCatalog.find(envelope.eventType(), envelope.schemaVersion())
                .ifPresent(definition -> definition.fields().values().stream()
                        .filter(EventFieldDefinition::sensitive)
                        .map(EventFieldDefinition::fieldName)
                        .filter(fieldName -> envelope.payload().containsKey(fieldName))
                        .findFirst()
                        .ifPresent(fieldName -> {
                            throw new IllegalArgumentException(
                                    "sensitive event payload field is not allowed for MQ delivery: " + fieldName
                            );
                        }));
    }

    private String serialize(String listenerName, EventEnvelope envelope) {
        try {
            return objectMapper.writeValueAsString(new EventMessagingPayload(listenerName, envelope));
        } catch (JacksonException exception) {
            throw new MessageException("failed to serialize domain event message", exception);
        }
    }

    private static Map<String, String> headers(String listenerName, EventEnvelope envelope) {
        return Map.of(
                "eventType", envelope.eventType(),
                "schemaVersion", Integer.toString(envelope.schemaVersion()),
                "aggregateType", envelope.aggregateType(),
                "aggregateId", envelope.aggregateId(),
                "listenerName", listenerName
        );
    }

    private static Long contextId(EventEnvelope envelope, String key) {
        String value = contextText(envelope, key);
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(key + " context value must be a long", exception);
        }
    }

    private static String contextText(EventEnvelope envelope, String key) {
        return requireText(envelope.context().get(key), key + " context value");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
