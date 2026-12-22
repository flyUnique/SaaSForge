package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = {ContractInstallationServicesAutoConfiguration.class,ContractInstallationPreviewPersistenceAutoConfiguration.class,AsyncTaskRuntimeAutoConfiguration.class})
@ConditionalOnBean({ContractTemplateInstallationService.class,ContractInstallationPreviewRepository.class,AsyncJobService.class,AsyncJobRepository.class,PlatformTransactionManager.class,Clock.class})
public class ContractInstallationPreviewSubmissionAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewSubmissionService.class)
    ContractInstallationPreviewSubmissionService contractInstallationPreviewSubmissionService(ContractTemplateInstallationService contracts,ContractInstallationPreviewRepository requests,
            AsyncJobService jobs,AsyncJobRepository repository,PlatformTransactionManager manager,Clock clock) {
        return new ContractInstallationPreviewSubmissionService(contracts,requests,jobs,repository,new TransactionTemplate(manager),MybatisPlusIdGenerator::nextId,clock);
    }
}
