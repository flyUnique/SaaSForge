package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.DocumentMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = DocumentSourceConfiguration.class)
@ConditionalOnBean({DocumentTemplateInstallationService.class, DocumentPortableArtifactExporter.class, InstallationMaterialRepository.class, PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class DocumentContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentMetadataContributor documentMetadataContributor(DocumentTemplateInstallationService service, DocumentPortableArtifactExporter exporter,
            InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new DocumentMetadataContributor(service, exporter, materials, json, mapper, clock);
    }
}
