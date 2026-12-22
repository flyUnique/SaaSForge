package io.saasforge.todo.autoconfigure;

import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.todo.adapter.messaging.TodoCloseListener;
import io.saasforge.todo.adapter.messaging.TodoEventListener;
import io.saasforge.todo.application.RegisteredTodoRuleRegistry;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoCloseRule;
import io.saasforge.todo.application.TodoCreateRule;
import io.saasforge.todo.application.TodoRuleProvider;
import io.saasforge.todo.application.TodoRuleRegistry;
import io.saasforge.todo.domain.TodoPriority;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class TodoRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TodoRuntimeAutoConfiguration.class))
            .withBean(TodoRepository.class, () -> mock(TodoRepository.class));

    @Test
    void registersEmptyRuleRegistryByDefault() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(TodoRuleRegistry.class);
            TodoRuleRegistry registry = context.getBean(TodoRuleRegistry.class);
            assertThat(registry).isInstanceOf(RegisteredTodoRuleRegistry.class);
            assertThat(registry.createRules(1L)).isEmpty();
            assertThat(registry.findCreateRule(1L, "PaymentConfirmed")).isEmpty();
            assertThat(registry.closeBizTypes(1L, "BillPaid")).isEmpty();
        });
    }

    @Test
    void aggregatesTodoRuleProvidersIntoRuleRegistry() {
        contextRunner
                .withBean(TodoRuleProvider.class, () -> provider(
                        1L,
                        List.of(TodoCreateRule.forRole(
                                "finance_review",
                                "billing.payment-proof.submitted",
                                "复核付款",
                                null,
                                TodoPriority.HIGH,
                                variables -> "FINANCE",
                                "ORDER",
                                variables -> variables.get("orderId")
                        )),
                        List.of(new TodoCloseRule("order.paid", "ORDER"))
                ))
                .run(context -> {
                    TodoRuleRegistry registry = context.getBean(TodoRuleRegistry.class);
                    assertThat(registry.findCreateRule(1L, "billing.payment-proof.submitted"))
                            .get()
                            .extracting(TodoCreateRule::ruleCode)
                            .isEqualTo("finance_review");
                    assertThat(registry.closeBizTypes(1L, "order.paid")).containsExactly("ORDER");
                });
    }

    @Test
    void backsOffWhenCustomRuleRegistryIsProvided() {
        TodoRuleRegistry custom = new RegisteredTodoRuleRegistry(List.of());

        contextRunner
                .withBean(TodoRuleRegistry.class, () -> custom)
                .run(context -> assertThat(context.getBean(TodoRuleRegistry.class)).isSameAs(custom));
    }

    @Test
    void registersMessagingListenersWhenAppContextResolverIsAvailable() {
        contextRunner
                .withBean(AppContextResolver.class, TodoRuntimeAutoConfigurationTest::appContextResolver)
                .withBean(TodoEventTenantContextResolver.class, () -> tenantId -> new io.saasforge.security.TenantContext(tenantId, "company", "COMPANY", "Company", 7L))
                .run(context -> {
                    assertThat(context).hasSingleBean(TodoApplicationService.class);
                    assertThat(context).hasSingleBean(TodoEventListener.class);
                    assertThat(context).hasSingleBean(TodoCloseListener.class);
                });
    }

    @Test
    void doesNotRegisterMessagingListenersWithoutAppContextResolver() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(TodoApplicationService.class);
            assertThat(context).doesNotHaveBean(TodoEventListener.class);
            assertThat(context).doesNotHaveBean(TodoCloseListener.class);
        });
    }

    @Test
    void doesNotInventTenantMetadataWhenTenantResolverIsMissing() {
        contextRunner.withBean(AppContextResolver.class, TodoRuntimeAutoConfigurationTest::appContextResolver)
                .run(context -> {
                    assertThat(context).hasSingleBean(TodoApplicationService.class);
                    assertThat(context).doesNotHaveBean(TodoEventListener.class);
                    assertThat(context).doesNotHaveBean(TodoCloseListener.class);
                });
    }

    private static AppContextResolver appContextResolver() {
        return appId -> new AppContext(appId, "app-" + appId, "App " + appId, 0L);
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
