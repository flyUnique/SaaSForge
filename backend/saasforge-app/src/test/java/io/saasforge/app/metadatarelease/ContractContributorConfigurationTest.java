package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.ContractMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.ContractPortableArtifactExporter;
import io.saasforge.app.metadatarelease.config.ContractContributorConfiguration;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractInstallationPublicationService;
import io.saasforge.contract.application.ContractInstallationPreviewSubmissionService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.MetadataApplicationContributor;
import io.saasforge.metadatarelease.port.MetadataContributor;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractContributorConfigurationTest {
    @Test void completeNativePreviewPublicationAndDocumentContractsEnableBothProtocols() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractContributorConfiguration.class))
                .withBean(PortableArtifactJson.class,PortableArtifactJson::new)
                .withBean(ObjectMapper.class,()->new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build())
                .withBean(Clock.class,Clock::systemUTC)
                .withBean(io.saasforge.contract.application.ContractSigningIdentityApplicationService.class,()->mock(io.saasforge.contract.application.ContractSigningIdentityApplicationService.class))
                .withBean(InstallationMaterialRepository.class,()->mock(InstallationMaterialRepository.class))
                .withBean(ContractTemplateInstallationService.class,()->mock(ContractTemplateInstallationService.class))
                .withBean(ContractInstallationPublicationService.class,()->mock(ContractInstallationPublicationService.class))
                .withBean(ContractInstallationPreviewSubmissionService.class,()->mock(ContractInstallationPreviewSubmissionService.class))
                .withBean(ContractTemplateValidationService.class,()->mock(ContractTemplateValidationService.class))
                .withBean(ContractInstallationPreviewRepository.class,()->mock(ContractInstallationPreviewRepository.class))
                .withBean(ContractInstallationPreviewProofRepository.class,()->mock(ContractInstallationPreviewProofRepository.class))
                .withBean(ContractPortableArtifactExporter.class,()->mock(ContractPortableArtifactExporter.class));
        runner.run(context->assertThat(context).hasNotFailed().doesNotHaveBean(ContractMetadataContributor.class));
        runner.withBean(DocumentTemplateInstallationService.class,()->mock(DocumentTemplateInstallationService.class)).run(context->{
            assertThat(context).hasNotFailed().hasSingleBean(ContractMetadataContributor.class);
            assertThat(context.getBean(MetadataContributor.class)).isSameAs(context.getBean(MetadataApplicationContributor.class));
        });
    }
}
