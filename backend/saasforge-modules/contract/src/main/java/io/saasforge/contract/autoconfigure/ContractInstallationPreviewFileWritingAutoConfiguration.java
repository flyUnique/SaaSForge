package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.file.ContractInstallationPreviewExecutionGuard;
import io.saasforge.contract.adapter.file.FileModuleContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after={ContractInstallationPreviewFileAutoConfiguration.class,FileRuntimeAutoConfiguration.class})
@ConditionalOnBean({FileApplicationService.class,FileRepository.class,ContractInstallationPreviewExecutionGuard.class,PlatformTransactionManager.class})
public class ContractInstallationPreviewFileWritingAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewFiles.class)
    ContractInstallationPreviewFiles contractInstallationPreviewFiles(FileApplicationService files,FileRepository repository,ContractInstallationPreviewExecutionGuard authority,PlatformTransactionManager manager) {
        return new FileModuleContractInstallationPreviewFiles(files,repository,authority,new TransactionTemplate(manager));
    }
}
