package io.saasforge.managedfunction.autoconfigure;

import io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ManagedFunctionNativeAutoConfigurationTest {
    final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ManagedFunctionNativeAutoConfiguration.class))
            .withBean(DataSource.class,() -> mock(DataSource.class))
            .withBean(PlatformTransactionManager.class,() -> mock(PlatformTransactionManager.class))
            .withBean(ManagedFunctionService.class,() -> mock(ManagedFunctionService.class));
    @Test void owningNativeMechanismIsAssembledWithoutCallbackCredentials() {
        runner.run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ManagedFunctionNativeInvocationRepository.class)
                    .hasSingleBean(ManagedFunctionNativeInvocationService.class);
        });
    }
    @Test void anExplicitOwningRepositoryIsRespectedWithoutDisablingTheService() {
        var supplied=mock(ManagedFunctionNativeInvocationRepository.class);
        runner.withBean(ManagedFunctionNativeInvocationRepository.class,() -> supplied).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ManagedFunctionNativeInvocationRepository.class)
                    .hasSingleBean(ManagedFunctionNativeInvocationService.class);
            assertThat(context.getBean(ManagedFunctionNativeInvocationRepository.class)).isSameAs(supplied);
        });
    }
}
