package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.SandboxPortableArtifactExporter;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.autoconfigure.SandboxConfigurationInstallationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {SandboxConfigurationInstallationAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({SandboxConfigurationInstallationService.class, IamAuthenticationService.class, PortableArtifactJson.class})
public class SandboxSourceConfiguration {
    @Bean @ConditionalOnMissingBean
    SandboxPortableArtifactExporter sandboxPortableArtifactExporter(SandboxConfigurationInstallationService service, IamAuthenticationService authentication, PortableArtifactJson json) {
        return new SandboxPortableArtifactExporter(service, authentication, json);
    }
}
