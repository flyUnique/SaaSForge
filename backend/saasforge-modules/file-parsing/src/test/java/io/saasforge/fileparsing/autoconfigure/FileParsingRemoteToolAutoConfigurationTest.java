package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolSource;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingRemoteToolAutoConfigurationTest {
    final ApplicationContextRunner runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingRemoteToolAutoConfiguration.class));
    @Test void defaultMechanismExistsWithoutNativeCredentialsOrExecutors() {
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(FileParseToolEnvelopeCodec.class)
                .hasSingleBean(FileParseRemoteToolCompletionService.class).hasSingleBean(FileParseRemoteToolSourcePort.class)
                .doesNotHaveBean(ManagedFunctionToolSource.class));
    }
    @Test void actualOwningRepositoryContributesItsExactProducerSource() {
        runner.withBean(ManagedFunctionNativeInvocationRepository.class,() -> mock(ManagedFunctionNativeInvocationRepository.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(ManagedFunctionToolSource.class)
                        .hasSingleBean(FileParseRemoteToolCompletionService.class));
    }
}
