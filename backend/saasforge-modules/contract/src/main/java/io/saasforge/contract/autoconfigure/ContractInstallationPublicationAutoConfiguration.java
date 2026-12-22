package io.saasforge.contract.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.contract.application.ContractInstallationPublicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPublicationFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ContractManagementAutoConfiguration.class,ContractInstallationPublicationFilesAutoConfiguration.class,ContractInstallationPreviewProofPersistenceAutoConfiguration.class})
@ConditionalOnBean({ContractTemplateInstallationService.class,ContractInstallationPreviewRepository.class,ContractInstallationPreviewProofRepository.class,
        ContractTemplateRepository.class,ContractTemplateVersionRepository.class,ContractTemplateOptionRepository.class,DocumentTemplateInstallationService.class,
        ContractInstallationPublicationFiles.class,NativeInstallationJournal.class,Clock.class,io.saasforge.contract.application.ContractTemplateValidationService.class})
public class ContractInstallationPublicationAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPublicationService.class)
    ContractInstallationPublicationService contractInstallationPublicationService(ContractTemplateInstallationService contracts,ContractInstallationPreviewRepository requests,
            ContractInstallationPreviewProofRepository proofs,ContractTemplateRepository roots,ContractTemplateVersionRepository versions,ContractTemplateOptionRepository options,
            DocumentTemplateInstallationService documents,ContractInstallationPublicationFiles files,NativeInstallationJournal journal,Clock clock,io.saasforge.contract.application.ContractTemplateValidationService validation) {
        return new ContractInstallationPublicationService(contracts,requests,proofs,roots,versions,options,documents,files,journal,MybatisPlusIdGenerator::nextId,clock,validation);
    }
}
