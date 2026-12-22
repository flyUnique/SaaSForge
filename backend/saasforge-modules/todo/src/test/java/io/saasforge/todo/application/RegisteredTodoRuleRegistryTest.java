package io.saasforge.todo.application;

import io.saasforge.todo.domain.TodoPriority;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegisteredTodoRuleRegistryTest {

    @Test
    void findsCreateRulesByAppIdAndEventType() {
        TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(userRule("app1_review", "shared.event")), List.of()),
                provider(2L, List.of(userRule("app2_review", "shared.event")), List.of())
        ));

        assertThat(registry.findCreateRule(1L, "shared.event"))
                .get()
                .extracting(TodoCreateRule::ruleCode)
                .isEqualTo("app1_review");
        assertThat(registry.findCreateRule(2L, "shared.event"))
                .get()
                .extracting(TodoCreateRule::ruleCode)
                .isEqualTo("app2_review");
        assertThat(registry.findCreateRule(3L, "shared.event")).isEmpty();
    }

    @Test
    void scopesCloseRulesByAppId() {
        TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(), List.of(new TodoCloseRule("business.completed", "ORDER"))),
                provider(2L, List.of(), List.of(new TodoCloseRule("business.completed", "INVOICE")))
        ));

        assertThat(registry.closeBizTypes(1L, "business.completed")).containsExactly("ORDER");
        assertThat(registry.closeBizTypes(2L, "business.completed")).containsExactly("INVOICE");
        assertThat(registry.closeBizTypes(3L, "business.completed")).isEmpty();
    }

    @Test
    void detectsRegisteredEventTypesAcrossAppsForListeners() {
        TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(userRule("review", "review.requested")), List.of()),
                provider(2L, List.of(), List.of(new TodoCloseRule("business.completed", "ORDER")))
        ));

        assertThat(registry.hasAnyCreateRule("review.requested")).isTrue();
        assertThat(registry.hasAnyCloseRule("business.completed")).isTrue();
        assertThat(registry.hasAnyCreateRule("unknown.event")).isFalse();
        assertThat(registry.hasAnyCloseRule("unknown.event")).isFalse();
    }

    @Test
    void rejectsDuplicateCreateRuleCodeWithinSameApp() {
        TodoCreateRule first = userRule("review", "first.event");
        TodoCreateRule second = userRule("review", "second.event");

        assertThatThrownBy(() -> new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(first, second), List.of())
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate todo create rule code");
    }

    @Test
    void rejectsDuplicateCreateEventWithinSameApp() {
        TodoCreateRule first = userRule("first_review", "review.requested");
        TodoCreateRule second = userRule("second_review", "review.requested");

        assertThatThrownBy(() -> new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(first, second), List.of())
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate todo create event");
    }

    @Test
    void allowsSameRuleCodeAndEventInDifferentApps() {
        TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(
                provider(1L, List.of(userRule("review", "review.requested")), List.of()),
                provider(2L, List.of(userRule("review", "review.requested")), List.of())
        ));

        assertThat(registry.findCreateRule(1L, "review.requested")).isPresent();
        assertThat(registry.findCreateRule(2L, "review.requested")).isPresent();
    }

    private static TodoCreateRule userRule(String ruleCode, String eventType) {
        return TodoCreateRule.forUser(
                ruleCode,
                eventType,
                "Review {{bizId}}",
                null,
                TodoPriority.NORMAL,
                variables -> Long.valueOf(variables.get("assigneeUserId")),
                "TEST_BIZ",
                variables -> variables.get("bizId")
        );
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
