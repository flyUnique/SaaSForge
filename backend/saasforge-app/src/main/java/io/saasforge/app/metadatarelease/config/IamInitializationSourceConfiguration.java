package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.IamInitializationPortableArtifactExporter;
import io.saasforge.iam.application.IamInitializationInstallationService;
import io.saasforge.iam.autoconfigure.IamInitializationInstallationAutoConfiguration;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={IamInitializationInstallationAutoConfiguration.class,MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({IamInitializationInstallationService.class,IamAccessRepository.class,PortableArtifactJson.class})
public class IamInitializationSourceConfiguration {
    @Bean @ConditionalOnMissingBean(IamInitializationPortableArtifactExporter.class)
    IamInitializationPortableArtifactExporter iamInitializationPortableArtifactExporter(IamInitializationInstallationService service,IamAccessRepository access,PortableArtifactJson json){
        return new IamInitializationPortableArtifactExporter(service,access,json);
    }
}
