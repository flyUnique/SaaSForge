package io.saasforge.app.metadatarelease.config;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.autoconfigure.AiPromptInstallationAutoConfiguration;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={AiPromptInstallationAutoConfiguration.class,IamPersistenceAutoConfiguration.class,MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({AiPromptInstallationService.class,IamAuthenticationService.class,AiModelProfileRegistry.class,IamAccessRepository.class,PortableArtifactJson.class})
public class AiPromptSourceConfiguration {
    @Bean @ConditionalOnMissingBean(AiPromptPortableArtifactExporter.class)
    AiPromptPortableArtifactExporter aiPromptPortableArtifactExporter(AiPromptInstallationService service,IamAuthenticationService authentication,
            AiModelProfileRegistry models,IamAccessRepository permissions,PortableArtifactJson json){
        return new AiPromptPortableArtifactExporter(service,authentication,models,permissions,json);
    }
}
