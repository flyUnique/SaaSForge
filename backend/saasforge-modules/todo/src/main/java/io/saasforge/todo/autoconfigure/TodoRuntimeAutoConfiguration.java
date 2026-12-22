package io.saasforge.todo.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.security.AppContextResolver;
import io.saasforge.todo.adapter.messaging.TodoCloseListener;
import io.saasforge.todo.adapter.messaging.TodoEventListener;
import io.saasforge.todo.application.RegisteredTodoRuleRegistry;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoRuleProvider;
import io.saasforge.todo.application.TodoRuleRegistry;
import io.saasforge.todo.port.TodoRepository;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = TodoPersistenceAutoConfiguration.class)
@ConditionalOnClass(TodoApplicationService.class)
public class TodoRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock todoClock() {
        return Clock.systemUTC();
    }

    @Bean
    @ConditionalOnMissingBean(TodoRuleRegistry.class)
    public TodoRuleRegistry todoRuleRegistry(List<TodoRuleProvider> ruleProviders) {
        return new RegisteredTodoRuleRegistry(ruleProviders);
    }

    @Bean
    @ConditionalOnBean(TodoRepository.class)
    @ConditionalOnMissingBean(TodoApplicationService.class)
    public TodoApplicationService todoApplicationService(
            TodoRepository repository,
            TodoRuleRegistry ruleRegistry,
            Clock clock
    ) {
        return new TodoApplicationService(
                repository,
                ruleRegistry,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({TodoRepository.class, AppContextResolver.class, TodoEventTenantContextResolver.class})
    @ConditionalOnMissingBean(TodoEventListener.class)
    public TodoEventListener todoEventListener(
            TodoApplicationService applicationService,
            TodoRuleRegistry ruleRegistry,
            AppContextResolver appContextResolver,
            TodoEventTenantContextResolver tenantContextResolver
    ) {
        return new TodoEventListener(applicationService, ruleRegistry, appContextResolver, tenantContextResolver);
    }

    @Bean
    @ConditionalOnBean({TodoRepository.class, AppContextResolver.class, TodoEventTenantContextResolver.class})
    @ConditionalOnMissingBean(TodoCloseListener.class)
    public TodoCloseListener todoCloseListener(
            TodoApplicationService applicationService,
            TodoRuleRegistry ruleRegistry,
            AppContextResolver appContextResolver,
            TodoEventTenantContextResolver tenantContextResolver
    ) {
        return new TodoCloseListener(applicationService, ruleRegistry, appContextResolver, tenantContextResolver);
    }
}
