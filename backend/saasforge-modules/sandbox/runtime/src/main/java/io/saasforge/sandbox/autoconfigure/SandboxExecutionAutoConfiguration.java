package io.saasforge.sandbox.autoconfigure;

import io.saasforge.sandbox.application.SandboxGateway;
import io.saasforge.sandbox.application.execution.DefaultSandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.sandbox.application.file.SandboxFileTransferFacade;
import io.saasforge.sandbox.config.SandboxRuntimeProperties;
import io.saasforge.sandbox.port.SandboxArtifactPort;
import io.saasforge.sandbox.port.SandboxInstanceRepository;
import io.saasforge.sandbox.port.SandboxOperationRepository;
import io.saasforge.sandbox.port.SandboxProcessRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import java.time.Clock;

@AutoConfiguration(after = SandboxAsyncTaskAutoConfiguration.class)
@ConditionalOnProperty(prefix = "saasforge.sandbox", name = "enabled", havingValue = "true")
public class SandboxExecutionAutoConfiguration {
    @Bean
    @ConditionalOnBean({
            SandboxGateway.class,
            SandboxInstanceRepository.class,
            SandboxOperationRepository.class,
            SandboxProcessRepository.class,
            SandboxArtifactPort.class
    })
    @ConditionalOnMissingBean(SandboxExecutionFacade.class)
    public DefaultSandboxExecutionFacade sandboxExecutionFacade(
            SandboxGateway gateway,
            SandboxInstanceRepository instances,
            SandboxOperationRepository operations,
            SandboxProcessRepository processes,
            SandboxArtifactPort artifactPort,
            SandboxSystemActorPolicy systemActorPolicy,
            SandboxRuntimeProperties properties,
            Clock clock,
            SandboxFileTransferFacade fileTransfers
    ) {
        return new DefaultSandboxExecutionFacade(
                gateway,
                instances,
                operations,
                processes,
                artifactPort,
                systemActorPolicy,
                properties,
                clock,
                fileTransfers
        );
    }

}
