package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.contract.adapter.metrics.MicrometerContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningInstructionFactory;
import io.saasforge.contract.application.ContractSigningSelectionResolver;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.autoconfigure.DocumentPersistenceAutoConfiguration;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.autoconfigure.DocumentPublicationAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {
        ContractAdapterAutoConfiguration.class,
        ContractTemplateValidationAutoConfiguration.class,
        DocumentPersistenceAutoConfiguration.class,
        DocumentPublicationAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        JacksonAutoConfiguration.class
})
public class ContractManagementAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ContractPdfLayoutValidator.class)
    ContractPdfLayoutValidator contractPdfLayoutValidator() {
        return new ContractPdfLayoutValidator();
    }

    @Bean
    @ConditionalOnMissingBean(ContractPdfWorkflowMetrics.class)
    ContractPdfWorkflowMetrics contractPdfWorkflowMetrics(
            ObjectProvider<MeterRegistry> meterRegistryProvider
    ) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        return registry == null
                ? ContractPdfWorkflowMetrics.noop()
                : new MicrometerContractPdfWorkflowMetrics(registry);
    }

    @Bean
    @ConditionalOnBean({
            ContractSigningEntityRepository.class,
            ContractSignerProfileRepository.class,
            ContractSigningAuthorizationRepository.class,
            ContractSealProfileRepository.class,
            Clock.class
    })
    @ConditionalOnMissingBean(ContractSigningIdentityApplicationService.class)
    ContractSigningIdentityApplicationService contractSigningIdentityApplicationService(
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSigningAuthorizationRepository authorizationRepository,
            ContractSealProfileRepository sealRepository,

            Clock clock
    ) {
        return new ContractSigningIdentityApplicationService(
                entityRepository,
                signerRepository,
                authorizationRepository,
                sealRepository,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({
            ContractTemplateVersionRepository.class,
            ContractSigningEntityRepository.class,
            ContractSignerProfileRepository.class,
            ContractSigningAuthorizationRepository.class,
            ContractSealProfileRepository.class,
            Clock.class
    })
    @ConditionalOnMissingBean(ContractSigningSelectionResolver.class)
    ContractSigningSelectionResolver contractSigningSelectionResolver(
            ContractTemplateVersionRepository versionRepository,
            ContractSigningEntityRepository entityRepository,
            ContractSignerProfileRepository signerRepository,
            ContractSigningAuthorizationRepository authorizationRepository,
            ContractSealProfileRepository sealRepository,
            Clock clock
    ) {
        return new ContractSigningSelectionResolver(
                versionRepository,
                entityRepository,
                signerRepository,
                authorizationRepository,
                sealRepository,
                clock
        );
    }

    @Bean
    @ConditionalOnBean({
            ContractTemplateRepository.class,
            ContractTemplateVersionRepository.class,
            ContractTemplateOptionRepository.class,
            ContractTemplateValidationService.class,
            ContractInstanceRepository.class,
            DocumentPublishedContentReader.class,
            ContractSigningEntityRepository.class,
            ContractSignerProfileRepository.class,
            ContractSigningAuthorizationRepository.class,
            ContractSealProfileRepository.class,
            Clock.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean(ContractTemplateApplicationService.class)
    ContractTemplateApplicationService contractTemplateApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractTemplateOptionRepository optionRepository,
            ContractInstanceRepository instanceRepository,
            ContractTemplateValidationService validationService,
            ObjectProvider<ContractTemplatePreviewApplicationService> previewServiceProvider,
            ContractPdfLayoutValidator layoutValidator,

            Clock clock,
            ObjectMapper objectMapper
    ) {
        return new ContractTemplateApplicationService(
                templateRepository,
                versionRepository,
                optionRepository,
                validationService,
                MybatisPlusIdGenerator::nextId,
                clock,
                objectMapper,
                previewServiceProvider.getIfAvailable(),
                layoutValidator,
                instanceRepository
        );
    }

    @Bean
    @ConditionalOnBean({
            ContractTemplateRepository.class,
            ContractTemplateVersionRepository.class,
            ContractDocumentRenderPort.class,
            AsyncJobService.class,
            AsyncJobControlService.class,
            AsyncJobRepository.class,
            ContractFilePort.class,
            Clock.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean(ContractTemplatePreviewApplicationService.class)
    ContractTemplatePreviewApplicationService contractTemplatePreviewApplicationService(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            AsyncJobService jobService,
            AsyncJobControlService jobControlService,
            AsyncJobRepository jobRepository,
            ContractFilePort filePort,
            Clock clock,
            ObjectMapper objectMapper
    ) {
        return new ContractTemplatePreviewApplicationService(
                templateRepository,
                versionRepository,
                renderPort,
                jobService,
                jobControlService,
                jobRepository,
                filePort,
                clock,
                objectMapper
        );
    }

    @Bean
    @ConditionalOnBean({
            ContractInstanceRepository.class,
            ContractTemplateRepository.class,
            ContractTemplateVersionRepository.class,
            ContractSigningEntityRepository.class,
            ContractSignerProfileRepository.class,
            ContractSigningAuthorizationRepository.class,
            ContractSealProfileRepository.class,
            AsyncJobService.class,
            AsyncJobControlService.class,
            Clock.class
    })
    @ConditionalOnMissingBean(ContractApplicationService.class)
    ContractApplicationService contractApplicationService(
            ContractInstanceRepository instanceRepository,
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractSigningSelectionResolver selectionResolver,
            AsyncJobService jobService,
            AsyncJobControlService jobControlService,
            Clock clock
    ) {
        return new ContractApplicationService(
                instanceRepository,
                templateRepository,
                versionRepository,
                selectionResolver,
                jobService,
                jobControlService,
                MybatisPlusIdGenerator::nextId,
                clock
        );
    }

    @Bean
    @ConditionalOnBean(Clock.class)
    @ConditionalOnMissingBean(ContractSigningInstructionFactory.class)
    ContractSigningInstructionFactory contractSigningInstructionFactory(Clock clock) {
        return new ContractSigningInstructionFactory(clock);
    }
}
