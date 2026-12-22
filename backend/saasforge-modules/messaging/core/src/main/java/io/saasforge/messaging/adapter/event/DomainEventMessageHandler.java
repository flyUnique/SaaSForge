package io.saasforge.messaging.adapter.event;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.security.TraceContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class DomainEventMessageHandler implements MessageHandler {

    private static final String CONSUMER_CODE = "domain-event";

    private final Map<String, DomainEventListener> listeners;
    private final ObjectMapper objectMapper;

    public DomainEventMessageHandler(List<DomainEventListener> listeners, ObjectMapper objectMapper) {
        this.listeners = Objects.requireNonNull(listeners, "listeners must not be null").stream()
                .collect(Collectors.toUnmodifiableMap(DomainEventListener::listenerName, Function.identity()));
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public String consumerCode() {
        return CONSUMER_CODE;
    }

    @Override
    public String channelCode() {
        return MessagingOutboxEventPublisher.CHANNEL_CODE;
    }

    @Override
    public void handle(MessageEnvelope envelope) {
        EventMessagingPayload payload = deserialize(Objects.requireNonNull(envelope, "envelope must not be null"));
        Map<String, String> context = payload.envelope().context();
        if (!envelope.executionScope().name().equals(context.get("executionScope"))
                || !envelope.traceId().equals(context.get(EventMessagingContextKeys.TRACE_ID))
                || !envelope.tenantId().toString().equals(context.get(EventMessagingContextKeys.TENANT_ID))
                || !Objects.equals(envelope.sourceAppId() == null ? null : envelope.sourceAppId().toString(), context.get(EventMessagingContextKeys.SOURCE_APP_ID))) {
            throw new MessageException("domain event scope does not match message context");
        }
        DomainEventListener listener = listeners.get(payload.listenerName());
        if (listener == null) {
            throw new MessageException("domain event listener is not configured: " + payload.listenerName());
        }
        if (listener.dispatchMode() != EventDispatchMode.MQ_ASYNC) {
            throw new MessageException("domain event listener must use MQ_ASYNC dispatch mode: " + payload.listenerName());
        }
        TraceContext.runWithTraceId(
                payload.envelope().context().get(EventMessagingContextKeys.TRACE_ID),
                () -> listener.onEvent(payload.envelope())
        );
    }

    private EventMessagingPayload deserialize(MessageEnvelope envelope) {
        try {
            return objectMapper.readValue(envelope.payload(), EventMessagingPayload.class);
        } catch (JacksonException exception) {
            throw new MessageException("failed to deserialize domain event message", exception);
        }
    }
}
