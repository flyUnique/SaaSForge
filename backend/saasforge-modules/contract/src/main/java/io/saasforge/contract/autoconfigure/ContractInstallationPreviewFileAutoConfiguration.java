package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.file.ContractInstallationPreviewExecutionGuard;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = AsyncTaskPersistenceAutoConfiguration.class)
@ConditionalOnBean({AsyncJobRepository.class, Clock.class, ContractInstallationPreviewExecutionAccessPort.class})
public class ContractInstallationPreviewFileAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewExecutionGuard.class)
    ContractInstallationPreviewExecutionGuard contractInstallationPreviewExecutionGuard(
            AsyncJobRepository jobs, Clock clock, ContractInstallationPreviewExecutionAccessPort access) {
        return new ContractInstallationPreviewExecutionGuard(jobs, clock, access);
    }
}
