package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.autoconfigure.ContractInstallationServicesAutoConfiguration;
import io.saasforge.contract.autoconfigure.ContractManagementAutoConfiguration;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DocumentSourceConfiguration.class, ContractInstallationServicesAutoConfiguration.class, ContractManagementAutoConfiguration.class})
@ConditionalOnBean({ContractTemplateInstallationService.class, DocumentTemplateInstallationService.class, DocumentPortableArtifactExporter.class,
        ContractSigningIdentityApplicationService.class, PortableArtifactJson.class})
public class ContractSourceConfiguration {
    @Bean
    @ConditionalOnMissingBean(ContractPortableArtifactExporter.class)
    ContractPortableArtifactExporter contractPortableArtifactExporter(ContractTemplateInstallationService contracts, DocumentTemplateInstallationService documents,
            DocumentPortableArtifactExporter documentExporter, ContractSigningIdentityApplicationService identities, PortableArtifactJson json) {
        return new ContractPortableArtifactExporter(contracts, documents, documentExporter, identities, json);
    }
}
