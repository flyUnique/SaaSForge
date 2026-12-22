package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.adapter.asynctask.FileParseTerminalJobReconciler;
import io.saasforge.fileparsing.application.operation.FileParseLifecycleService;
import io.saasforge.fileparsing.port.FileParseTerminalJobRecoveryPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {FileParsingRuntimeAutoConfiguration.class, FileParsingExecutionUnitPersistenceAutoConfiguration.class})
@ConditionalOnBean({FileParseTerminalJobRecoveryPort.class, AsyncJobRepository.class, FileParseLifecycleService.class})
public class FileParsingTerminalRecoveryAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public FileParseTerminalJobReconciler fileParseTerminalJobReconciler(FileParseTerminalJobRecoveryPort pending,
            AsyncJobRepository jobs, FileParseLifecycleService lifecycle) {
        return new FileParseTerminalJobReconciler(pending, jobs, lifecycle);
    }
}
