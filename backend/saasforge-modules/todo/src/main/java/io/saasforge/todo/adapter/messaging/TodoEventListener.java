package io.saasforge.todo.adapter.messaging;

import io.saasforge.error.ErrorType;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.todo.application.CreateTodoFromEventCommand;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoException;
import io.saasforge.todo.application.TodoRuleRegistry;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class TodoEventListener implements DomainEventListener {

    public static final String LISTENER_NAME = "todo.event-listener";

    private final TodoApplicationService applicationService;
    private final TodoRuleRegistry ruleRegistry;
    private final AppContextResolver appContextResolver;
    private final TodoEventTenantContextResolver tenantContextResolver;

    public TodoEventListener(
            TodoApplicationService applicationService,
            TodoRuleRegistry ruleRegistry,
            AppContextResolver appContextResolver,
            TodoEventTenantContextResolver tenantContextResolver
    ) {
        this.applicationService = Objects.requireNonNull(applicationService, "applicationService must not be null");
        this.ruleRegistry = Objects.requireNonNull(ruleRegistry, "ruleRegistry must not be null");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver must not be null");
        this.tenantContextResolver = Objects.requireNonNull(tenantContextResolver, "tenantContextResolver must not be null");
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
        if (!ruleRegistry.hasAnyCreateRule(envelope.eventType())) {
            return;
        }
        try {
            applicationService.createFromEvent(new CreateTodoFromEventCommand(
                    securityContext(envelope, appContextResolver, tenantContextResolver),
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.aggregateType(),
                    envelope.aggregateId(),
                    variables(envelope.payload())
            ));
        } catch (TodoException ex) {
            if (ex.errorType() != ErrorType.NOT_FOUND) {
                throw ex;
            }
        }
    }

    static SecurityContext securityContext(EventEnvelope envelope, AppContextResolver appContextResolver,
            TodoEventTenantContextResolver tenantContextResolver) {
        String eventId = envelope.eventId();
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("event id must not be blank");
        }
        StandardEventContext standardContext = StandardEventContext.from(envelope.context(), appContextResolver);
        Long tenantId = standardContext.tenantId();
        TenantContext tenantContext = Objects.requireNonNull(tenantContextResolver.resolve(tenantId),
                "resolved tenantContext must not be null");
        if (!tenantId.equals(tenantContext.tenantId())) {
            throw new IllegalArgumentException("resolved tenant does not match trusted event tenant");
        }
        return SecurityContext.systemExecution(
                tenantContext,
                standardContext.sourceAppContext(),
                standardContext.traceId(),
                "event:" + eventId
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

}
