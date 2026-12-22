package io.saasforge.app.metadatarelease;

import io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.DocumentPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.ContractSourceConfiguration;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractSourceConfigurationTest {
    @Test void exportRequiresQualifiedNativeDocumentAndIdentityServices() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractSourceConfiguration.class))
                .withBean(PortableArtifactJson.class,PortableArtifactJson::new)
                .withBean(ContractTemplateInstallationService.class,()->mock(ContractTemplateInstallationService.class))
                .withBean(DocumentTemplateInstallationService.class,()->mock(DocumentTemplateInstallationService.class))
                .withBean(ContractSigningIdentityApplicationService.class,()->mock(ContractSigningIdentityApplicationService.class));
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(ContractPortableArtifactExporter.class));
        runner.withBean(DocumentPortableArtifactExporter.class,()->mock(DocumentPortableArtifactExporter.class))
                .run(context->assertThat(context).hasNotFailed().hasSingleBean(ContractPortableArtifactExporter.class));
    }
}
