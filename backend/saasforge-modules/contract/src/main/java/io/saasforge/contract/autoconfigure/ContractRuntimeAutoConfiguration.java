package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractGenerationAttemptFence;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.ContractSigningInstructionFactory;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.publisher.EventPublisher;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;

import java.time.Clock;

@AutoConfiguration(after = {
        ContractAdapterAutoConfiguration.class,
        ContractManagementAutoConfiguration.class
})
public class ContractRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ContractPdfLayoutValidator.class)
    ContractPdfLayoutValidator contractPdfLayoutValidator() {
        return new ContractPdfLayoutValidator();
    }

    @Bean
    @ConditionalOnBean({AsyncJobRepository.class, Clock.class})
    ContractGenerationAttemptFence contractGenerationAttemptFence(AsyncJobRepository jobs, Clock clock) {
        return new ContractGenerationAttemptFence(jobs, clock);
    }

    @Bean
    @ConditionalOnBean({
            ContractInstanceRepository.class,
            AsyncJobRepository.class,
            ContractTemplateVersionRepository.class,
            ContractDocumentRenderPort.class,
            ContractPdfConversionPort.class,
            ContractFilePort.class,
            EventPublisher.class,
            Clock.class
    })
    @ConditionalOnMissingBean(ContractGenerationApplicationService.class)
    ContractGenerationApplicationService contractGenerationApplicationService(
            ContractInstanceRepository instanceRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            ContractPdfConversionPort conversionPort,
            ContractPdfLayoutValidator layoutValidator,
            ContractFilePort filePort,
            Clock clock,
            @Lazy EventPublisher eventPublisher,
            ObjectProvider<ContractPdfWorkflowMetrics> metricsProvider,
            ContractGenerationAttemptFence attempts
    ) {
        return new ContractGenerationApplicationService(
                instanceRepository,
                versionRepository,
                renderPort,
                conversionPort,
                layoutValidator,
                filePort,
                clock,
                eventPublisher,
                metricsProvider.getIfAvailable(ContractPdfWorkflowMetrics::noop),
                attempts
        );
    }

    @Bean
    @ConditionalOnBean({
            ContractInstanceRepository.class,
            AsyncJobRepository.class,
            EsignFlowRepository.class,
            EsignApplicationService.class,
            ContractSigningInstructionFactory.class,
            ContractFilePort.class,
            EventPublisher.class,
            Clock.class
    })
    @ConditionalOnMissingBean(ContractSigningApplicationService.class)
    ContractSigningApplicationService contractSigningApplicationService(
            ContractInstanceRepository contractRepository,
            EsignFlowRepository flowRepository,
            EsignApplicationService esignApplicationService,
            ContractSigningInstructionFactory instructionFactory,
            ContractFilePort filePort,
            @Lazy EventPublisher eventPublisher,
            Clock clock,
            ContractGenerationAttemptFence attempts
    ) {
        return new ContractSigningApplicationService(
                contractRepository,
                flowRepository,
                esignApplicationService,
                instructionFactory,
                filePort,
                eventPublisher,
                clock,
                attempts
        );
    }
}
