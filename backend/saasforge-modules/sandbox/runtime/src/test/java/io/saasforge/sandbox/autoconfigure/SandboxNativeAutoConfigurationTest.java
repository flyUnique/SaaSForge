package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.port.SandboxNativeDispatchGuard;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SandboxNativeAutoConfigurationTest {
    final ApplicationContextRunner runner=new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SandboxNativePersistenceAutoConfiguration.class,SandboxNativeExecutionAutoConfiguration.class))
            .withBean(DataSource.class,() -> mock(DataSource.class))
            .withBean(PlatformTransactionManager.class,() -> mock(PlatformTransactionManager.class));
    @Test void originalFactsAndDispatchGuardRemainAvailableWithoutProviderOrExecutionConfiguration() {
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(SandboxNativeExecutionRepository.class)
                .hasSingleBean(SandboxNativeDispatchGuard.class).doesNotHaveBean(SandboxNativeExecutionService.class));
    }
    @Test void theExternalExecutionFacadeAndPolicyAssembleTheNativeService() {
        runner.withBean(SandboxExecutionFacade.class,() -> mock(SandboxExecutionFacade.class))
                .withBean(SandboxSystemActorPolicy.class,() -> mock(SandboxSystemActorPolicy.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(SandboxNativeExecutionService.class)
                        .hasSingleBean(SandboxNativeExecutionRepository.class).hasSingleBean(SandboxNativeDispatchGuard.class));
    }
}
