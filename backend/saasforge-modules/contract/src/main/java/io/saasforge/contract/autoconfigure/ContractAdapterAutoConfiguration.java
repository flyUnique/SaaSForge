package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskPersistenceAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.document.DocumentModuleContractRenderPort;
import io.saasforge.contract.adapter.esign.ContractEsignBindingSubjectResolver;
import io.saasforge.contract.adapter.file.FileModuleContractFilePort;
import io.saasforge.contract.adapter.retention.ContractTemplatePreviewFileRetentionContributor;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.autoconfigure.DocumentRenderingAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentPublicationAutoConfiguration;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AuthorizationPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

import java.time.Clock;

@AutoConfiguration(
        after = {
                ContractPersistenceAutoConfiguration.class,
                DocumentRenderingAutoConfiguration.class,
                DocumentPublicationAutoConfiguration.class,
                AsyncTaskPersistenceAutoConfiguration.class,
                FileRuntimeAutoConfiguration.class,
                JacksonAutoConfiguration.class
        },
        afterName = "io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
        beforeName = "io.saasforge.esign.autoconfigure.EsignRuntimeAutoConfiguration"
)
public class ContractAdapterAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            DocumentPublishedContentReader.class,
            DocumentRenderApplicationService.class
    })
    @ConditionalOnMissingBean(ContractDocumentRenderPort.class)
    DocumentModuleContractRenderPort contractDocumentRenderPort(
            DocumentPublishedContentReader published,
            DocumentRenderApplicationService renderService,
            org.springframework.beans.factory.ObjectProvider<FileApplicationService> files
    ) {
        return new DocumentModuleContractRenderPort(published, renderService, files.getIfAvailable());
    }

    @Bean
    @ConditionalOnBean({FileApplicationService.class, FileRepository.class, org.springframework.transaction.PlatformTransactionManager.class})
    @ConditionalOnMissingBean(ContractFilePort.class)
    FileModuleContractFilePort contractFilePort(
            FileApplicationService fileApplicationService,
            FileRepository fileRepository,
            org.springframework.transaction.PlatformTransactionManager transactionManager
    ) {
        return new FileModuleContractFilePort(fileApplicationService, fileRepository,
                new org.springframework.transaction.support.TransactionTemplate(transactionManager));
    }

    @Bean
    @ConditionalOnBean({FileRepository.class, TemporaryFileLifecycleApplicationService.class})
    @ConditionalOnMissingBean(ContractTemplatePreviewFileRetentionContributor.class)
    ContractTemplatePreviewFileRetentionContributor contractTemplatePreviewFileRetentionContributor(
            FileRepository fileRepository,
            TemporaryFileLifecycleApplicationService lifecycle
    ) {
        return new ContractTemplatePreviewFileRetentionContributor(fileRepository, lifecycle);
    }



    @Bean
    @ConditionalOnBean({
            ContractSigningEntityRepository.class,
            ContractSignerProfileRepository.class,
            ContractSealProfileRepository.class
    })
    @ConditionalOnMissingBean(EsignBindingSubjectResolverPort.class)
    ContractEsignBindingSubjectResolver contractEsignBindingSubjectResolver(
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSealProfileRepository sealRepository
    ) {
        return new ContractEsignBindingSubjectResolver(entityRepository, signerRepository, sealRepository);
    }
}
