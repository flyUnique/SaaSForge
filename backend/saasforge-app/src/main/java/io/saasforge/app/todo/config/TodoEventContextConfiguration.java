package io.saasforge.app.todo.config;

import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.todo.autoconfigure.TodoRuntimeAutoConfiguration;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = IamPersistenceAutoConfiguration.class, before = TodoRuntimeAutoConfiguration.class)
public class TodoEventContextConfiguration {
    @Bean
    @ConditionalOnBean(IamTenantService.class)
    @ConditionalOnMissingBean(TodoEventTenantContextResolver.class)
    public TodoEventTenantContextResolver todoEventTenantContextResolver(IamTenantService tenantService) {
        return tenantService::requireActiveTenantContext;
    }
}
