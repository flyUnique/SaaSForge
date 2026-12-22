package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={SandboxNativePersistenceAutoConfiguration.class,SandboxExecutionAutoConfiguration.class})
@ConditionalOnBean({SandboxNativeExecutionRepository.class,SandboxExecutionFacade.class,SandboxSystemActorPolicy.class})
public class SandboxNativeExecutionAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(SandboxNativeExecutionService.class)
    public SandboxNativeExecutionService sandboxNativeExecutionService(SandboxNativeExecutionRepository repository,SandboxExecutionFacade facade,
            SandboxSystemActorPolicy policy,ObjectProvider<Clock> clocks) {
        return new SandboxNativeExecutionService(repository,facade,policy,clocks.getIfAvailable(Clock::systemUTC));
    }
}
