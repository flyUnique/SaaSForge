package io.saasforge.todo.adapter.messaging;

import io.saasforge.event.model.EventEnvelope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.todo.adapter.memory.InMemoryTodoRepository;
import io.saasforge.todo.application.CloseTodosByEventCommand;
import io.saasforge.todo.application.CreateTodoFromEventCommand;
import io.saasforge.todo.application.RegisteredTodoRuleRegistry;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoCloseRule;
import io.saasforge.todo.application.TodoCreateRule;
import io.saasforge.todo.application.TodoRuleProvider;
import io.saasforge.todo.application.TodoRuleRegistry;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.domain.TodoStatus;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TodoMessagingAdapterTest {

    private static final String REVIEW_REQUESTED = "todo.test.review.requested";
    private static final String REVIEW_COMPLETED = "todo.test.review.completed";

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-10T09:00:00Z"), ZoneOffset.UTC);

    @Test
    void eventTenantMetadataIsResolvedInsteadOfInvented() {
        var envelope = new EventEnvelope("tenant-context-event", REVIEW_REQUESTED, 1, "TEST_ORDER", "9001",
                clock.instant(), Map.of(), eventContext());
        var context = TodoEventListener.securityContext(envelope, appContextResolver(), tenantContextResolver());
        assertThat(context.tenantContext()).isEqualTo(new io.saasforge.security.TenantContext(
                1L, "company-one", "COMPANY", "Company One", 7L));
    }

    @Test
    void createAndCloseListenersHandleMatchingEvents() {
        InMemoryTodoRepository repository = new InMemoryTodoRepository();
        TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(provider(1L, List.of(
                TodoCreateRule.forUser(
                        "payment_review",
                        REVIEW_REQUESTED,
                        "复核付款",
                        null,
                        TodoPriority.HIGH,
                        variables -> Long.valueOf(variables.get("assigneeUserId")),
                        "TEST_ORDER",
                        variables -> variables.get("bizId")
                )
        ), List.of(new TodoCloseRule(REVIEW_COMPLETED, "TEST_ORDER")))));
        TodoApplicationService service = new TodoApplicationService(
                repository, registry, new AtomicLong(1)::incrementAndGet, clock
        );

        new TodoEventListener(service, registry, appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-1",
                REVIEW_REQUESTED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of("assigneeUserId", 1001L, "bizId", "9001"),
                eventContext()
        ));

        TodoItem created = repository.findByIdempotencyKey(1L, 1L, "payment_review:evt-1").orElseThrow();
        assertThat(created.status()).isEqualTo(TodoStatus.OPEN);

        new TodoCloseListener(service, registry, appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-2",
                REVIEW_COMPLETED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of("bizId", "9001"),
                eventContext()
        ));

        assertThat(repository.findById(1L, 1L, created.id())).get()
                .extracting(TodoItem::status)
                .isEqualTo(TodoStatus.CANCELLED);
    }

    @Test
    void createListenerIgnoresUnknownEvents() {
        InMemoryTodoRepository repository = new InMemoryTodoRepository();
        TodoApplicationService service = new TodoApplicationService(
                repository, new RegisteredTodoRuleRegistry(List.of()), new AtomicLong(1)::incrementAndGet, clock
        );

        new TodoEventListener(service, new RegisteredTodoRuleRegistry(List.of()), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-x",
                "UnknownEvent",
                1,
                "ORDER",
                "1",
                clock.instant(),
                Map.of(),
                eventContext()
        ));

        assertThat(repository.pageVisible(1L,
                1L,
                1L,
                java.util.Set.of(),
                java.util.Set.of(),
                null,
                null, 1, 20).items()).isEmpty();
    }

    @Test
    void createListenerIgnoresUnknownEventsWithoutSourceAppId() {
        InMemoryTodoRepository repository = new InMemoryTodoRepository();
        TodoApplicationService service = new TodoApplicationService(
                repository, new RegisteredTodoRuleRegistry(List.of()), new AtomicLong(1)::incrementAndGet, clock
        );

        new TodoEventListener(service, new RegisteredTodoRuleRegistry(List.of()), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-no-app",
                "UnknownEvent",
                1,
                "ORDER",
                "1",
                clock.instant(),
                Map.of(),
                Map.of("executionScope", "APP", "tenantId", "101")
        ));

        assertThat(repository.pageVisible(1L,
                1L,
                1L,
                java.util.Set.of(),
                java.util.Set.of(),
                null,
                null, 1, 20).items()).isEmpty();
    }

    @Test
    void createListenerRejectsEventWithoutSourceAppId() {
        RecordingTodoApplicationService service = new RecordingTodoApplicationService(clock);

        assertThatThrownBy(() -> new TodoEventListener(service, registryWithCreateRule(), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-missing-app",
                REVIEW_REQUESTED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of(),
                Map.of("executionScope", "APP", "tenantId", "101")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppId");
    }

    @Test
    void createListenerUsesSourceAppFromEventContext() {
        RecordingTodoApplicationService service = new RecordingTodoApplicationService(clock);

        new TodoEventListener(service, registryWithCreateRule(), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-app-2",
                REVIEW_REQUESTED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of(),
                eventContext(101L, 2L)
        ));

        assertThat(service.lastCreateCommand().context().appId()).isEqualTo(2L);
        assertThat(service.lastCreateCommand().context().appCode()).isEqualTo("app-b");
    }

    @Test
    void closeListenerRejectsEventWithoutSourceAppId() {
        RecordingTodoApplicationService service = new RecordingTodoApplicationService(clock);

        assertThatThrownBy(() -> new TodoCloseListener(service, registryWithCloseRule(), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-close-missing-app",
                REVIEW_COMPLETED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of(),
                Map.of("executionScope", "APP", "tenantId", "101")
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("sourceAppId");
    }

    @Test
    void closeListenerUsesSourceAppFromEventContext() {
        RecordingTodoApplicationService service = new RecordingTodoApplicationService(clock);

        new TodoCloseListener(service, registryWithCloseRule(), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-close-app-2",
                REVIEW_COMPLETED,
                1,
                "TEST_ORDER",
                "9001",
                clock.instant(),
                Map.of(),
                eventContext(101L, 2L)
        ));

        assertThat(service.lastCloseCommand().context().appId()).isEqualTo(2L);
        assertThat(service.lastCloseCommand().context().appCode()).isEqualTo("app-b");
    }

    @Test
    void closeListenerIgnoresUnknownEventsWithoutSourceAppId() {
        RecordingTodoApplicationService service = new RecordingTodoApplicationService(clock);

        new TodoCloseListener(service, new RegisteredTodoRuleRegistry(List.of()), appContextResolver(), tenantContextResolver()).onEvent(new EventEnvelope(
                "evt-close-no-app",
                "UnknownEvent",
                1,
                "ORDER",
                "1",
                clock.instant(),
                Map.of(),
                Map.of("executionScope", "APP", "tenantId", "101")
        ));

        assertThat(service.lastCloseCommand()).isNull();
    }

    private static Map<String, String> eventContext() {
        return eventContext(1L, 1L);
    }

    private static Map<String, String> eventContext(Long tenantId, Long sourceAppId) {
        AppContext appContext = appContextResolver().requireAppContext(sourceAppId);
        return Map.of(
                "executionScope", "APP",
                "tenantId", tenantId.toString(),
                "sourceAppId", sourceAppId.toString(),
                "sourceAppCode", appContext.appCode(),
                "sourceAppName", appContext.appName(),
                "sourceAppVersion", Long.toString(appContext.appVersion())
        );
    }

    private static io.saasforge.todo.port.TodoEventTenantContextResolver tenantContextResolver() {
        return tenantId -> new io.saasforge.security.TenantContext(tenantId, "company-one", "COMPANY", "Company One", 7L);
    }

    @Test
    void rejectsResolverReturningAnotherTenant() {
        var envelope = new EventEnvelope("tenant-context-event", REVIEW_REQUESTED, 1, "TEST_ORDER", "9001",
                clock.instant(), Map.of(), eventContext());
        assertThatThrownBy(() -> TodoEventListener.securityContext(envelope, appContextResolver(),
                tenantId -> new io.saasforge.security.TenantContext(2L, "company-two", "COMPANY", "Company Two", 8L)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("trusted event tenant");
    }

    private static AppContextResolver appContextResolver() {
        return appId -> {
            if (appId.equals(1L)) {
                return new AppContext(1L, "app-one", "App One", 0L);
            }
            if (appId.equals(2L)) {
                return new AppContext(2L, "app-b", "Secondary App", 0L);
            }
            throw new IllegalArgumentException("unknown app: " + appId);
        };
    }

    private static TodoRuleRegistry registryWithCreateRule() {
        return new RegisteredTodoRuleRegistry(List.of(provider(1L, List.of(
                TodoCreateRule.forUser(
                        "payment_review",
                        REVIEW_REQUESTED,
                        "复核付款",
                        null,
                        TodoPriority.HIGH,
                        variables -> Long.valueOf(variables.get("assigneeUserId")),
                        "TEST_ORDER",
                        variables -> variables.get("bizId")
                )
        ), List.of())));
    }

    private static TodoRuleRegistry registryWithCloseRule() {
        return new RegisteredTodoRuleRegistry(List.of(provider(1L, List.of(), List.of(
                new TodoCloseRule(REVIEW_COMPLETED, "TEST_ORDER")
        ))));
    }

    private static final class RecordingTodoApplicationService extends TodoApplicationService {

        private CreateTodoFromEventCommand lastCreateCommand;
        private CloseTodosByEventCommand lastCloseCommand;

        private RecordingTodoApplicationService(Clock clock) {
            super(new InMemoryTodoRepository(), new RegisteredTodoRuleRegistry(List.of()), () -> 1L, clock);
        }

        @Override
        public TodoItem createFromEvent(CreateTodoFromEventCommand command) {
            this.lastCreateCommand = command;
            return null;
        }

        @Override
        public int closeByEvent(CloseTodosByEventCommand command) {
            this.lastCloseCommand = command;
            return 0;
        }

        private CreateTodoFromEventCommand lastCreateCommand() {
            return lastCreateCommand;
        }

        private CloseTodosByEventCommand lastCloseCommand() {
            return lastCloseCommand;
        }
    }

    private static TodoRuleProvider provider(
            Long appId,
            Collection<TodoCreateRule> createRules,
            Collection<TodoCloseRule> closeRules
    ) {
        return new TodoRuleProvider() {
            @Override
            public Long appId() {
                return appId;
            }

            @Override
            public Collection<TodoCreateRule> createRules() {
                return createRules;
            }

            @Override
            public Collection<TodoCloseRule> closeRules() {
                return closeRules;
            }
        };
    }
}
