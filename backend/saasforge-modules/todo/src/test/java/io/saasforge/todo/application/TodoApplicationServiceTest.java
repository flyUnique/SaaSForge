package io.saasforge.todo.application;

import io.saasforge.error.ErrorType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.todo.adapter.memory.InMemoryTodoRepository;
import io.saasforge.todo.domain.TodoAssigneeType;
import io.saasforge.todo.domain.TodoCloseReason;
import io.saasforge.todo.domain.TodoItem;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.domain.TodoStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TodoApplicationServiceTest {

    private static final Long APP_1 = 1L;
    private static final Long APP_2 = 2L;
    private static final String USER_REVIEW_REQUESTED = "todo.test.user-review.requested";
    private static final String CUSTOMER_REVIEW_REQUESTED = "todo.test.customer-review.requested";
    private static final String ROLE_REVIEW_REQUESTED = "todo.test.role-review.requested";
    private static final String REVIEW_COMPLETED = "todo.test.review.completed";

    private final Clock clock = Clock.fixed(Instant.parse("2026-07-10T08:00:00Z"), ZoneOffset.UTC);
    private final AtomicLong ids = new AtomicLong(1000);
    private InMemoryTodoRepository repository;
    private TodoRuleRegistry registry;
    private TodoApplicationService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryTodoRepository();
        registry = new RegisteredTodoRuleRegistry(List.of(provider(APP_1, List.of(
                TodoCreateRule.forUser(
                        "payment_review",
                        USER_REVIEW_REQUESTED,
                        "复核付款 {{orderNo}}",
                        "订单已付款，请复核",
                        TodoPriority.HIGH,
                        variables -> Long.valueOf(variables.get("assigneeUserId")),
                        "TEST_ORDER",
                        variables -> variables.get("bizId")
                ),
                TodoCreateRule.forCustomer(
                        "customer_supplement",
                        CUSTOMER_REVIEW_REQUESTED,
                        "请补充资料",
                        null,
                        TodoPriority.NORMAL,
                        variables -> Long.valueOf(variables.get("customerId")),
                        "TEST_CUSTOMER",
                        variables -> variables.get("bizId")
                ),
                TodoCreateRule.forRole(
                        "ops_timeout",
                        ROLE_REVIEW_REQUESTED,
                        "节点超时 {{nodeCode}}",
                        null,
                        TodoPriority.HIGH,
                        variables -> variables.get("roleCode"),
                        "TEST_NODE",
                        variables -> variables.get("bizId")
                )
        ), List.of(new TodoCloseRule(REVIEW_COMPLETED, "TEST_ORDER")))));
        service = new TodoApplicationService(repository, registry, ids::incrementAndGet, clock);
    }

    @Test
    void createsTodoFromEventIdempotently() {
        CreateTodoFromEventCommand command = new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-1",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        );

        TodoItem first = service.createFromEvent(command);
        TodoItem second = service.createFromEvent(command);

        assertThat(first.id()).isEqualTo(second.id());
        assertThat(first.title()).isEqualTo("复核付款 A-1");
        assertThat(first.assigneeType()).isEqualTo(TodoAssigneeType.USER);
        assertThat(first.idempotencyKey()).isEqualTo("payment_review:evt-1");
        assertThat(repository.findById(1L, 1L, first.id())).contains(first);
    }

    @Test
    void doesNotUseCreateRuleFromAnotherApp() {
        assertThatThrownBy(() -> service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_2, 1001L, Set.of(), Set.of()),
                "evt-app-2",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        )))
                .isInstanceOf(TodoException.class)
                .extracting(ex -> ((TodoException) ex).errorCode())
                .isEqualTo("TODO_RULE_NOT_FOUND");

        assertThat(repository.pageVisible(1L,
                1L,
                1001L,
                Set.of(),
                Set.of(),
                null,
                TodoStatus.OPEN, 1, 20).items()).isEmpty();
    }

    @Test
    void closesOpenTodosByBizEvent() {
        TodoItem created = service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-2",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        ));

        int closed = service.closeByEvent(new CloseTodosByEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-close",
                REVIEW_COMPLETED,
                "TEST_ORDER",
                "9001",
                Map.of("bizId", "9001")
        ));

        assertThat(closed).isEqualTo(1);
        assertThat(repository.findById(1L, 1L, created.id())).get()
                .extracting(TodoItem::status, TodoItem::closeReason)
                .containsExactly(TodoStatus.CANCELLED, TodoCloseReason.AUTO_BIZ);
    }

    @Test
    void doesNotUseCloseRuleFromAnotherApp() {
        TodoItem created = service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-close-app-create",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        ));

        assertThatThrownBy(() -> service.closeByEvent(new CloseTodosByEventCommand(
                adminContext(APP_2, 1001L, Set.of(), Set.of()),
                "evt-close-app-2",
                REVIEW_COMPLETED,
                "TEST_ORDER",
                "9001",
                Map.of("bizId", "9001")
        )))
                .isInstanceOf(TodoException.class)
                .extracting(ex -> ((TodoException) ex).errorCode())
                .isEqualTo("TODO_CLOSE_RULE_NOT_FOUND");

        assertThat(repository.findById(1L, 1L, created.id())).get()
                .extracting(TodoItem::status)
                .isEqualTo(TodoStatus.OPEN);
    }

    @Test
    void filtersByAssigneeVisibility() {
        service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-3",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        ));
        service.createFromEvent(new CreateTodoFromEventCommand(
                customerContext(APP_1, 5001L),
                "evt-4",
                CUSTOMER_REVIEW_REQUESTED,
                "TEST_CUSTOMER",
                "8001",
                Map.of("customerId", "5001", "bizId", "8001")
        ));
        service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 2002L, Set.of("OPS"), Set.of(10L)),
                "evt-5",
                ROLE_REVIEW_REQUESTED,
                "TEST_NODE",
                "7001",
                Map.of("nodeCode", "N1", "roleCode", "OPS", "bizId", "7001")
        ));

        repository.save(TodoItem.open(2001L, 1L, APP_1, "Organization review", null,
                TodoPriority.NORMAL, TodoAssigneeType.ORG, 10L, null, "TEST_NODE", "org-1",
                "org-review", "evt-org", "org_review", "org-key", "{}", clock.instant()));

        List<TodoItem> forUser = service.listTodosPage(new TodoPageQuery(adminContext(APP_1, 1001L, Set.of(), Set.of()), TodoStatus.OPEN, 1, 20)).items();
        List<TodoItem> forCustomer = service.listTodosPage(new TodoPageQuery(customerContext(APP_1, 5001L), TodoStatus.OPEN, 1, 20)).items();
        List<TodoItem> forRole = service.listTodosPage(new TodoPageQuery(adminContext(APP_1, 2002L, Set.of("OPS"), Set.of()), TodoStatus.OPEN, 1, 20)).items();
        List<TodoItem> forOrg = service.listTodosPage(new TodoPageQuery(
                adminContext(APP_1, 2002L, Set.of(), Set.of(10L)), TodoStatus.OPEN, 1, 20)).items();
        List<TodoItem> otherUser = service.listTodosPage(new TodoPageQuery(adminContext(APP_1, 9999L, Set.of(), Set.of()), TodoStatus.OPEN, 1, 20)).items();

        assertThat(forUser).extracting(TodoItem::ruleCode).containsExactly("payment_review");
        assertThat(forCustomer).extracting(TodoItem::ruleCode).containsExactly("customer_supplement");
        assertThat(forRole).extracting(TodoItem::ruleCode).containsExactly("ops_timeout");
        assertThat(forOrg).extracting(TodoItem::ruleCode).containsExactly("org_review");
        assertThat(otherUser).isEmpty();
    }

    @Test
    void completeAndCancelOnlyUpdateTodo() {
        TodoItem created = service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-6",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        ));

        TodoItem done = service.complete(new CompleteTodoCommand(adminContext(APP_1, 1001L, Set.of(), Set.of()), created.id()));
        TodoItem cancelled = service.cancel(new CancelTodoCommand(adminContext(APP_1, 1001L, Set.of(), Set.of()), created.id()));

        assertThat(done.status()).isEqualTo(TodoStatus.DONE);
        assertThat(cancelled).isSameAs(done);
    }

    @Test
    void deniesCrossAssigneeAccess() {
        TodoItem created = service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-7",
                USER_REVIEW_REQUESTED,
                "TEST_ORDER",
                "9001",
                Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")
        ));

        assertThatThrownBy(() -> service.getTodo(new GetTodoQuery(adminContext(APP_1, 9999L, Set.of(), Set.of()), created.id())))
                .isInstanceOf(TodoException.class)
                .extracting(ex -> ((TodoException) ex).errorType())
                .isEqualTo(ErrorType.NOT_FOUND);
    }

    @Test
    void missingCreateRuleThrowsNotFound() {
        assertThatThrownBy(() -> service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()),
                "evt-x",
                "UnknownEvent",
                "TEST_ORDER",
                "1",
                Map.of()
        ))).isInstanceOf(TodoException.class)
                .extracting(ex -> ((TodoException) ex).errorCode())
                .isEqualTo("TODO_RULE_NOT_FOUND");
    }

    @Test
    void pagesVisibleTodosWithinTrustedAppAndAssignee() {
        for (long id = 1; id <= 5; id++) {
            repository.save(TodoItem.open(id, 1L, APP_1, "Todo " + id, null, TodoPriority.NORMAL,
                    TodoAssigneeType.USER, 1001L, null, "TEST", "ref", null, null, null,
                    "key-" + id, "{}", clock.instant()));
        }
        repository.save(TodoItem.open(10L, 1L, APP_2, "Other app", null, TodoPriority.NORMAL,
                TodoAssigneeType.USER, 1001L, null, "TEST", "ref", null, null, null,
                "key-10", "{}", clock.instant()));
        repository.save(TodoItem.open(11L, 1L, APP_1, "Other user", null, TodoPriority.NORMAL,
                TodoAssigneeType.USER, 2002L, null, "TEST", "ref", null, null, null,
                "key-11", "{}", clock.instant()));

        TodoPage page = service.listTodosPage(new TodoPageQuery(adminContext(APP_1, 1001L,
                Set.of(), Set.of()), TodoStatus.OPEN, 2, 2));

        assertThat(page.total()).isEqualTo(5);
        assertThat(page.items()).extracting(TodoItem::id).containsExactly(3L, 2L);
        assertThat(service.listTodosPage(new TodoPageQuery(adminContext(APP_2, 1001L,
                Set.of(), Set.of()), TodoStatus.OPEN, 1, 2)).items())
                .extracting(TodoItem::id).containsExactly(10L);
    }

    @Test
    void rejectsUnboundedTodoPageQueries() {
        SecurityContext context = adminContext(APP_1, 1001L, Set.of(), Set.of());
        assertThatThrownBy(() -> new TodoPageQuery(context, TodoStatus.OPEN, 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TodoPageQuery(context, TodoStatus.OPEN, 1, 101))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static SecurityContext adminContext(Long appId, Long userId, Set<String> roleCodes, Set<Long> orgIds) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 0L),
                appContext(appId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, userId, "admin-" + userId, "INTERNAL"),
                roleCodes,
                Set.of("todo:item:read", "todo:item:done", "todo:item:cancel"),
                List.of(),
                orgIds.isEmpty() ? null : orgIds.iterator().next(),
                orgIds,
                Set.of(),
                "trace-admin"
        );
    }

    @Test
    void identicalEventAndRuleCodesAreIdempotentWithinEachApp() {
        useSameRulesInBothApps();
        TodoItem first = createReview(APP_1, "shared-event");
        TodoItem second = createReview(APP_2, "shared-event");

        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(createReview(APP_1, "shared-event").id()).isEqualTo(first.id());
        assertThat(createReview(APP_2, "shared-event").id()).isEqualTo(second.id());
    }

    @Test
    void businessCompletionClosesOnlyTheOriginatingAppTodos() {
        useSameRulesInBothApps();
        TodoItem first = createReview(APP_1, "app-one-event");
        TodoItem second = createReview(APP_2, "app-two-event");

        int closed = service.closeByEvent(new CloseTodosByEventCommand(
                adminContext(APP_1, 1001L, Set.of(), Set.of()), "close-event", REVIEW_COMPLETED,
                "TEST_ORDER", "9001", Map.of("bizId", "9001")));

        assertThat(closed).isEqualTo(1);
        assertThat(service.getTodo(new GetTodoQuery(adminContext(APP_1, 1001L, Set.of(), Set.of()), first.id())).status())
                .isEqualTo(TodoStatus.CANCELLED);
        assertThat(service.getTodo(new GetTodoQuery(adminContext(APP_2, 1001L, Set.of(), Set.of()), second.id())).status())
                .isEqualTo(TodoStatus.OPEN);
    }

    @Test
    void sameAssigneeCannotReadOrModifyATodoFromAnotherApp() {
        TodoItem first = createReview(APP_1, "private-event");
        SecurityContext otherApp = adminContext(APP_2, 1001L, Set.of(), Set.of());

        assertThat(service.listTodosPage(new TodoPageQuery(otherApp, TodoStatus.OPEN, 1, 20)).items()).isEmpty();
        assertThatThrownBy(() -> service.getTodo(new GetTodoQuery(otherApp, first.id())))
                .isInstanceOf(TodoException.class);
        assertThatThrownBy(() -> service.complete(new CompleteTodoCommand(otherApp, first.id())))
                .isInstanceOf(TodoException.class);
        assertThatThrownBy(() -> service.markRead(new MarkTodoReadCommand(otherApp, first.id())))
                .isInstanceOf(TodoException.class);
    }

    private TodoItem createReview(Long appId, String eventId) {
        return service.createFromEvent(new CreateTodoFromEventCommand(
                adminContext(appId, 1001L, Set.of(), Set.of()), eventId, USER_REVIEW_REQUESTED,
                "TEST_ORDER", "9001", Map.of("orderNo", "A-1", "assigneeUserId", "1001", "bizId", "9001")));
    }

    private void useSameRulesInBothApps() {
        TodoCreateRule rule = TodoCreateRule.forUser("payment_review", USER_REVIEW_REQUESTED,
                "复核付款 {{orderNo}}", "订单已付款，请复核", TodoPriority.HIGH,
                variables -> Long.valueOf(variables.get("assigneeUserId")), "TEST_ORDER", variables -> variables.get("bizId"));
        List<TodoCloseRule> closeRules = List.of(new TodoCloseRule(REVIEW_COMPLETED, "TEST_ORDER"));
        registry = new RegisteredTodoRuleRegistry(List.of(provider(APP_1, List.of(rule), closeRules),
                provider(APP_2, List.of(rule), closeRules)));
        service = new TodoApplicationService(repository, registry, ids::incrementAndGet, clock);
    }

    private static SecurityContext customerContext(Long appId, Long customerId) {
        return new SecurityContext(
                new TenantContext(1L, "tenant-1", "PLATFORM", "Tenant 1", 0L),
                appContext(appId),
                new io.saasforge.security.SecurityActor(PrincipalType.CUSTOMER, customerId, "customer-" + customerId, null),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-customer"
        );
    }

    private static AppContext appContext(Long appId) {
        return new AppContext(appId, "app-" + appId, "App " + appId, 0L);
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
