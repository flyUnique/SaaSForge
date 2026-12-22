package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.IamInitializationMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.IamInitializationPortableArtifactExporter;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.EnvironmentBindingRegistry;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={IamInitializationSourceConfiguration.class,MetadataReleaseBindingConfiguration.class,
        io.saasforge.metadatarelease.autoconfigure.MetadataReleasePersistenceAutoConfiguration.class})
@ConditionalOnBean({IamInitializationInstallationService.class,IamInitializationPortableArtifactExporter.class,IamPermissionBindingCatalog.class,
        InstallationMaterialRepository.class,EnvironmentBindingRegistry.class,PortableArtifactJson.class,Clock.class})
public class IamInitializationContributorConfiguration {
    @Bean @ConditionalOnMissingBean(IamInitializationMetadataContributor.class)
    IamInitializationMetadataContributor iamInitializationMetadataContributor(IamInitializationInstallationService service,IamInitializationPortableArtifactExporter exporter,
            InstallationMaterialRepository materials,EnvironmentBindingRegistry bindings,IamPermissionBindingCatalog permissions,PortableArtifactJson json,Clock clock){
        return new IamInitializationMetadataContributor(service,exporter,materials,bindings,permissions,json,clock);
    }
}
