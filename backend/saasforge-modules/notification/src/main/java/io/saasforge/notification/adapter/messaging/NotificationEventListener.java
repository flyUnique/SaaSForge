package io.saasforge.notification.adapter.messaging;

import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.catalog.EventCatalog;
import io.saasforge.event.catalog.EventDefinition;
import io.saasforge.event.catalog.EventFieldDefinition;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.notification.application.CreateNotificationFromTriggerCommand;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.notification.application.NotificationTriggerResult;
import io.saasforge.notification.domain.MessageTriggerKey;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import io.saasforge.notification.port.NotificationEventAsyncOwner;
import java.util.Objects;
import java.util.logging.Logger;

public class NotificationEventListener implements DomainEventListener {

    public static final String LISTENER_NAME = "notification.event-listener";
    private static final Logger LOGGER = Logger.getLogger(NotificationEventListener.class.getName());

    private final NotificationApplicationService applicationService;
    private final EventCatalog eventCatalog;
    private final AppContextResolver appContextResolver;
    private final List<NotificationEventAsyncOwner> asyncOwners;

    public NotificationEventListener(
            NotificationApplicationService applicationService,
            EventCatalog eventCatalog,
            AppContextResolver appContextResolver
    ) {
        this(applicationService, eventCatalog, appContextResolver, List.of());
    }

    public NotificationEventListener(NotificationApplicationService applicationService, EventCatalog eventCatalog,
            AppContextResolver appContextResolver, List<NotificationEventAsyncOwner> owners) {
        this.applicationService = Objects.requireNonNull(applicationService, "applicationService must not be null");
        this.eventCatalog = Objects.requireNonNull(eventCatalog, "eventCatalog must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.asyncOwners = List.copyOf(owners);
    }

    @Override
    public String listenerName() {
        return LISTENER_NAME;
    }

    @Override
    public String eventType() {
        return WILDCARD_EVENT_TYPE;
    }

    @Override
    public EventDispatchMode dispatchMode() {
        return EventDispatchMode.SYNC_AFTER_COMMIT;
    }

    @Override
    public void onEvent(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        if (asyncOwners.stream().anyMatch(owner -> owner.owns(envelope.eventType(), envelope.schemaVersion()))) {
            return;
        }
        EventDefinition definition = eventCatalog.find(envelope.eventType(), envelope.schemaVersion())
                .filter(EventDefinition::notificationTriggerable)
                .orElse(null);
        if (definition == null) {
            return;
        }
        SecurityContext context = securityContext(envelope.context(), "event:" + envelope.eventId(), appContextResolver);
        String bizType = fallbackBusinessReference(
                conditionValue(definition, envelope.payload(), "bizType"),
                envelope.aggregateType()
        );
        String bizId = fallbackBusinessReference(
                conditionValue(definition, envelope.payload(), "bizId"),
                envelope.aggregateId()
        );
        NotificationTriggerResult result = applicationService.createFromTrigger(new CreateNotificationFromTriggerCommand(
                context,
                envelope.eventId(),
                MessageTriggerKey.event(envelope.eventType(), envelope.schemaVersion()),
                bizType,
                bizId,
                variables(envelope.payload()),
                notificationIdempotencyKey(envelope.payload())
        ));
        LOGGER.fine(() -> "notification trigger routed: triggerId=" + envelope.eventId()
                + ", triggerKind=EVENT, triggerCode=" + envelope.eventType()
                + ", schemaVersion=" + envelope.schemaVersion()
                + ", result=" + result.status());
    }

    static SecurityContext securityContext(
            Map<String, String> context,
            String executionReference,
            AppContextResolver appContextResolver
    ) {
        StandardEventContext standardContext = StandardEventContext.from(context, appContextResolver);
        Long tenantId = standardContext.tenantId();
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                standardContext.sourceAppContext(),
                standardContext.traceId(),
                executionReference
        );
    }

    static Map<String, String> variables(Map<String, Object> payload) {
        Map<String, String> variables = new LinkedHashMap<>();
        payload.forEach((key, value) -> {
            if (value != null) {
                variables.put(key, String.valueOf(value));
            }
        });
        return variables;
    }

    static String notificationIdempotencyKey(Map<String, Object> payload) {
        Object value = payload.get("notificationIdempotencyKey");
        if (value == null || String.valueOf(value).isBlank()) {
            return null;
        }
        return String.valueOf(value).trim();
    }

    private static String conditionValue(
            EventDefinition definition,
            Map<String, Object> payload,
            String fieldName
    ) {
        EventFieldDefinition field = definition.fields().get(fieldName);
        if (field == null || !field.conditionAllowed()) {
            return null;
        }
        if (field.sensitive()) {
            throw new IllegalArgumentException("event condition field must not be sensitive: " + fieldName);
        }
        Object value = payload.get(fieldName);
        if (value == null || String.valueOf(value).isBlank()) {
            if (field.required()) {
                throw new IllegalArgumentException("event condition field must be present: " + fieldName);
            }
            return null;
        }
        return String.valueOf(value);
    }

    private static String fallbackBusinessReference(String value, String fallback) {
        if (value != null && !value.isBlank()) {
            return value;
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback;
        }
        return null;
    }
}
