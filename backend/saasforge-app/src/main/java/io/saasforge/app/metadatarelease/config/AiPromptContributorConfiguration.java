package io.saasforge.app.metadatarelease.config;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProfileCatalogRepository;
import io.saasforge.app.metadatarelease.adapter.AiPromptMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={AiPromptSourceConfiguration.class,MetadataReleaseBindingConfiguration.class,MetadataReleasePersistenceAutoConfiguration.class})
@ConditionalOnBean({AiPromptInstallationService.class,AiPromptPortableArtifactExporter.class,InstallationMaterialRepository.class,
        AiModelProfileRegistry.class,AiModelProfileCapabilityResolver.class,AiModelDeploymentRevisionPort.class,AiModelProfileCatalogRepository.class,IamPermissionBindingCatalog.class,
        IamAuthenticationService.class,IamAppRepository.class,PortableArtifactJson.class,Clock.class})
public class AiPromptContributorConfiguration {
    @Bean @ConditionalOnMissingBean(AiPromptMetadataContributor.class)
    AiPromptMetadataContributor aiPromptMetadataContributor(AiPromptInstallationService service,AiPromptPortableArtifactExporter exporter,InstallationMaterialRepository materials,
            AiModelProfileRegistry profiles,AiModelProfileCapabilityResolver capabilities,AiModelDeploymentRevisionPort deployments,IamPermissionBindingCatalog permissions,
            IamAuthenticationService authentication,IamAppRepository apps,PortableArtifactJson json,Clock clock,AiModelProfileCatalogRepository modelCatalog){
        return new AiPromptMetadataContributor(service,exporter,materials,profiles,capabilities,deployments,permissions,authentication,apps,json,clock,modelCatalog);
    }
}
