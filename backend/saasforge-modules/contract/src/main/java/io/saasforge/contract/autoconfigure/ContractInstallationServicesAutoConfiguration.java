package io.saasforge.contract.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.contract.port.ContractTemplatePublicationRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfiguration(after = ContractInstallationPersistenceAutoConfiguration.class,
        afterName = {"io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration", "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration"})
@ConditionalOnBean({ContractTemplateInstallationRepository.class,ContractTemplatePublicationRepository.class,io.saasforge.contract.port.ContractTemplateVersionRepository.class,MetadataOwnerAuthorizationPort.class,
        NativeInstallationJournal.class,PlatformTransactionManager.class,Clock.class})
public class ContractInstallationServicesAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractTemplateInstallationService.class)
    ContractTemplateInstallationService contractTemplateInstallationService(ContractTemplateInstallationRepository repository,ContractTemplatePublicationRepository publications,
            io.saasforge.contract.port.ContractTemplateVersionRepository versions,MetadataOwnerAuthorizationPort authority,NativeInstallationJournal journal,PlatformTransactionManager manager,Clock clock) {
        return new ContractTemplateInstallationService(repository,publications,versions,authority,journal,new TransactionTemplate(manager),MybatisPlusIdGenerator::nextId,clock);
    }
}
