package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.WorkflowMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.WorkflowPortableArtifactExporter;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {WorkflowSourceConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({WorkflowTemplateInstallationService.class, WorkflowPortableArtifactExporter.class, InstallationMaterialRepository.class,
        PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class WorkflowContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    WorkflowMetadataContributor workflowMetadataContributor(WorkflowTemplateInstallationService service,
            WorkflowPortableArtifactExporter exporter, InstallationMaterialRepository materials, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new WorkflowMetadataContributor(service, exporter, materials, json, mapper, clock);
    }
}
