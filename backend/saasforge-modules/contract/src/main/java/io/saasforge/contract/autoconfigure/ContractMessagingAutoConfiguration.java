package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.adapter.esign.ContractEsignEventListener;
import io.saasforge.contract.adapter.messaging.ContractGenerateFailureHook;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.adapter.messaging.ContractTemplatePreviewJobHandler;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = ContractRuntimeAutoConfiguration.class)
public class ContractMessagingAutoConfiguration {

    @Bean
    @ConditionalOnBean({
            ContractTemplateRepository.class,
            ContractTemplateVersionRepository.class,
            ContractDocumentRenderPort.class,
            ContractPdfConversionPort.class,
            ContractPdfLayoutValidator.class,
            ContractFilePort.class,
            ObjectMapper.class
    })
    @ConditionalOnMissingBean(ContractTemplatePreviewJobHandler.class)
    ContractTemplatePreviewJobHandler contractTemplatePreviewJobHandler(
            ContractTemplateRepository templateRepository,
            ContractTemplateVersionRepository versionRepository,
            ContractDocumentRenderPort renderPort,
            ContractPdfConversionPort conversionPort,
            ContractPdfLayoutValidator layoutValidator,
            ContractFilePort filePort,
            ObjectMapper objectMapper,
            ObjectProvider<ContractPdfWorkflowMetrics> metricsProvider,
            AppContextResolver appContextResolver
    ) {
        return new ContractTemplatePreviewJobHandler(
                templateRepository,
                versionRepository,
                renderPort,
                conversionPort,
                layoutValidator,
                filePort,
                objectMapper,
                metricsProvider.getIfAvailable(ContractPdfWorkflowMetrics::noop),
                appContextResolver
        );
    }

    @Bean
    @ConditionalOnBean({ContractGenerationApplicationService.class, ContractSigningApplicationService.class})
    @ConditionalOnMissingBean(ContractGenerateJobHandler.class)
    ContractGenerateJobHandler contractGenerateJobHandler(
            ContractGenerationApplicationService generationService,
            ContractSigningApplicationService signingService,
            AppContextResolver appContextResolver
    ) {
        return new ContractGenerateJobHandler(generationService, signingService, appContextResolver);
    }

    @Bean
    @ConditionalOnBean(ContractGenerationApplicationService.class)
    @ConditionalOnMissingBean(ContractGenerateFailureHook.class)
    ContractGenerateFailureHook contractGenerateFailureHook(
            ContractGenerationApplicationService generationService
    ) {
        return new ContractGenerateFailureHook(generationService);
    }

    @Bean
    @ConditionalOnBean(ContractSigningApplicationService.class)
    @ConditionalOnMissingBean(ContractEsignEventListener.class)
    ContractEsignEventListener contractEsignEventListener(
            ContractSigningApplicationService signingService,
            AppContextResolver appContextResolver
    ) {
        return new ContractEsignEventListener(signingService, appContextResolver);
    }
}
