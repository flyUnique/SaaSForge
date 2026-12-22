package io.saasforge.app.todo.config;

import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.TenantContext;
import io.saasforge.todo.adapter.messaging.TodoCloseListener;
import io.saasforge.todo.adapter.messaging.TodoEventListener;
import io.saasforge.todo.autoconfigure.TodoRuntimeAutoConfiguration;
import io.saasforge.todo.port.TodoEventTenantContextResolver;
import io.saasforge.todo.port.TodoRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TodoEventContextConfigurationTest {
    @Test
    void appWiringResolvesRealTenantMetadataBeforeRegisteringEventListeners() {
        var tenants = mock(IamTenantService.class);
        var tenant = new TenantContext(8L, "company-eight", "COMPANY", "Company Eight", 12L);
        when(tenants.requireActiveTenantContext(8L)).thenReturn(tenant);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(TodoEventContextConfiguration.class, TodoRuntimeAutoConfiguration.class))
                .withBean(IamTenantService.class, () -> tenants)
                .withBean(TodoRepository.class, () -> mock(TodoRepository.class))
                .withBean(AppContextResolver.class, () -> id -> new AppContext(id, "app", "App", 1L))
                .run(context -> {
                    assertThat(context).hasSingleBean(TodoEventListener.class).hasSingleBean(TodoCloseListener.class);
                    assertThat(context.getBean(TodoEventTenantContextResolver.class).resolve(8L)).isSameAs(tenant);
                });
    }
}
