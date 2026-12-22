package io.saasforge.app.metadatarelease;

import io.saasforge.ai.application.AiPromptInstallationService;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.metadatarelease.adapter.AiPromptPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.AiPromptSourceConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AiPromptSourceConfigurationTest {
    @Test void sourceRequiresActualNativeOwnerAuthorizationAndCurrentPermissionCatalog() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AiPromptSourceConfiguration.class))
                .withBean(AiPromptInstallationService.class,()->mock(AiPromptInstallationService.class))
                .withBean(AiModelProfileRegistry.class,()->mock(AiModelProfileRegistry.class))
                .withBean(IamAccessRepository.class,()->mock(IamAccessRepository.class))
                .withBean(PortableArtifactJson.class,PortableArtifactJson::new);
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(AiPromptPortableArtifactExporter.class));
        runner.withBean(IamAuthenticationService.class,()->mock(IamAuthenticationService.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(AiPromptPortableArtifactExporter.class));
    }
}
