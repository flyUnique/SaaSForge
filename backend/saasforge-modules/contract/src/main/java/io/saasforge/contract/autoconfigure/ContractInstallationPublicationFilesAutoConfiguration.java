package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.file.FileModuleContractInstallationPublicationFiles;
import io.saasforge.contract.port.ContractInstallationPublicationFiles;
import io.saasforge.document.autoconfigure.DocumentInstallationServicesAutoConfiguration;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.file.application.FileApplicationService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ContractInstallationPreviewFileWritingAutoConfiguration.class,DocumentInstallationServicesAutoConfiguration.class})
@ConditionalOnBean({FileApplicationService.class,DocumentInstallationPublicationFiles.class})
public class ContractInstallationPublicationFilesAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPublicationFiles.class)
    ContractInstallationPublicationFiles contractInstallationPublicationFiles(FileApplicationService files,DocumentInstallationPublicationFiles documents) {
        return new FileModuleContractInstallationPublicationFiles(files,documents);
    }
}
