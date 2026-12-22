package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.asynctask.FileParseTerminalJobReconciler;
import io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.asynctask.port.AsyncJobReconciliationContributor;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class FileParsingTerminalRecoveryAutoConfigurationTest {
    @Test
    void registersDatabaseOnlySchedulerRecoveryFromExternalPorts() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(FileParsingTerminalRecoveryAutoConfiguration.class))
                .withBean(FileParseTerminalJobRecoveryPort.class, () -> mock(FileParseTerminalJobRecoveryPort.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(FileParseLifecycleService.class, () -> mock(FileParseLifecycleService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(FileParseTerminalJobReconciler.class);
                    assertThat(context).hasSingleBean(AsyncJobReconciliationContributor.class);
                });
    }
}
