package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.ContractMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractInstallationPublicationService;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.autoconfigure.ContractInstallationPublicationAutoConfiguration;
import io.saasforge.contract.autoconfigure.ContractInstallationPreviewSubmissionAutoConfiguration;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={ContractSourceConfiguration.class,ContractInstallationPublicationAutoConfiguration.class,ContractInstallationPreviewSubmissionAutoConfiguration.class,DocumentContributorConfiguration.class})
@ConditionalOnBean({ContractTemplateInstallationService.class,ContractInstallationPublicationService.class,ContractInstallationPreviewSubmissionService.class,
        io.saasforge.contract.application.ContractSigningIdentityApplicationService.class,ContractTemplateValidationService.class,ContractInstallationPreviewRepository.class,ContractInstallationPreviewProofRepository.class,
        DocumentTemplateInstallationService.class,ContractPortableArtifactExporter.class,InstallationMaterialRepository.class,PortableArtifactJson.class,ObjectMapper.class,Clock.class})
public class ContractContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean(ContractMetadataContributor.class)
    ContractMetadataContributor contractMetadataContributor(ContractTemplateInstallationService contracts,ContractInstallationPublicationService publications,
            ContractInstallationPreviewSubmissionService previews,ContractTemplateValidationService validation,ContractInstallationPreviewRepository requests,
            ContractInstallationPreviewProofRepository proofs,DocumentTemplateInstallationService documents,ContractPortableArtifactExporter exporter,
            InstallationMaterialRepository materials,PortableArtifactJson json,ObjectMapper mapper,Clock clock,
            io.saasforge.contract.application.ContractSigningIdentityApplicationService identities) {
        return new ContractMetadataContributor(contracts,publications,previews,validation,requests,proofs,documents,exporter,materials,json,mapper,clock,identities);
    }
}
