package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.WorkflowPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {WorkflowReleaseServicesConfiguration.class, IamPersistenceAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({WorkflowTemplateInstallationService.class, IamAuthenticationService.class, PortableArtifactJson.class})
public class WorkflowSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    WorkflowPortableArtifactExporter workflowPortableArtifactExporter(WorkflowTemplateInstallationService service,
            IamAuthenticationService authentication, PortableArtifactJson json) {
        return new WorkflowPortableArtifactExporter(service, authentication, json);
    }
}
