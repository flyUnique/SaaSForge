package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.application.ContractInstallationPreviewExecutor;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.autoconfigure.DocumentInstallationRenderingAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ContractInstallationPreviewFileWritingAutoConfiguration.class,ContractManagementAutoConfiguration.class,ContractEsignAdapterAutoConfiguration.class,DocumentInstallationRenderingAutoConfiguration.class})
@ConditionalOnBean({ContractTemplateInstallationService.class,ContractTemplateInstallationRepository.class,ContractInstallationPreviewRepository.class,ContractInstallationPreviewProofRepository.class,
        AsyncJobRepository.class,DocumentTemplateInstallationService.class,DocumentInstallationRenderApplicationService.class,ContractTemplateValidationService.class,
        ContractPdfConversionPort.class,ContractPdfLayoutValidator.class,ContractInstallationPreviewFiles.class,AppContextResolver.class,Clock.class,io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort.class})
public class ContractInstallationPreviewExecutionAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ContractInstallationPreviewExecutor.class)
    ContractInstallationPreviewExecutor contractInstallationPreviewExecutor(ContractTemplateInstallationService contracts,ContractTemplateInstallationRepository candidates,
            ContractInstallationPreviewRepository requests,ContractInstallationPreviewProofRepository proofs,AsyncJobRepository jobs,DocumentTemplateInstallationService documents,
            DocumentInstallationRenderApplicationService renderer,ContractTemplateValidationService validation,ContractPdfConversionPort conversion,ContractPdfLayoutValidator layout,
            ContractInstallationPreviewFiles files,AppContextResolver apps,Clock clock,io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort access) {
        return new ContractInstallationPreviewExecutor(contracts,candidates,requests,proofs,jobs,documents,renderer,validation,conversion,layout,files,apps,clock,access);
    }
}
