package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.autoconfigure.DocumentInstallationServicesAutoConfiguration;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DocumentInstallationServicesAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({DocumentTemplateInstallationService.class, FileApplicationService.class, PortableArtifactJson.class})
public class DocumentSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentPortableArtifactExporter documentPortableArtifactExporter(DocumentTemplateInstallationService service, FileApplicationService files, PortableArtifactJson json) {
        return new DocumentPortableArtifactExporter(service, files, json);
    }
}
