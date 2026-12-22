package io.saasforge.todo.adapter.messaging;

import io.saasforge.error.ErrorType;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import io.saasforge.todo.application.CloseTodosByEventCommand;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoException;
import io.saasforge.todo.application.TodoRuleRegistry;

import java.util.Objects;

public class TodoCloseListener implements DomainEventListener {

    public static final String LISTENER_NAME = "todo.close-listener";

    private final TodoApplicationService applicationService;
    private final TodoRuleRegistry ruleRegistry;
    private final AppContextResolver appContextResolver;
    private final TodoEventTenantContextResolver tenantContextResolver;

    public TodoCloseListener(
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
        if (!ruleRegistry.hasAnyCloseRule(envelope.eventType())) {
            return;
        }
        try {
            applicationService.closeByEvent(new CloseTodosByEventCommand(
                    TodoEventListener.securityContext(envelope, appContextResolver, tenantContextResolver),
                    envelope.eventId(),
                    envelope.eventType(),
                    envelope.aggregateType(),
                    envelope.aggregateId(),
                    TodoEventListener.variables(envelope.payload())
            ));
        } catch (TodoException ex) {
            if (ex.errorType() != ErrorType.NOT_FOUND) {
                throw ex;
            }
        }
    }
}
