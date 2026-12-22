package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.application.ContractInstallationPublicationService;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.port.ContractInstallationPublicationFiles;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationPublicationConfigurationTest {
    @Test void publicationNeedsEveryNativeWitnessAndIndependentFileFence() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                ContractInstallationPublicationFilesAutoConfiguration.class, ContractInstallationPublicationAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPublicationService.class)
                .doesNotHaveBean(ContractInstallationPublicationFiles.class));
        var qualified = runner.withBean(ContractTemplateInstallationService.class, () -> mock(ContractTemplateInstallationService.class))
                .withBean(ContractInstallationPreviewRepository.class, () -> mock(ContractInstallationPreviewRepository.class))
                .withBean(ContractInstallationPreviewProofRepository.class, () -> mock(ContractInstallationPreviewProofRepository.class))
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class, () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractTemplateOptionRepository.class, () -> mock(ContractTemplateOptionRepository.class))
                .withBean(DocumentTemplateInstallationService.class, () -> mock(DocumentTemplateInstallationService.class))
                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(io.saasforge.contract.application.ContractTemplateValidationService.class,()->mock(io.saasforge.contract.application.ContractTemplateValidationService.class));
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPublicationService.class)
                .doesNotHaveBean(ContractInstallationPublicationFiles.class));
        qualified.withBean(DocumentInstallationPublicationFiles.class, () -> mock(DocumentInstallationPublicationFiles.class))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPublicationService.class)
                        .hasSingleBean(ContractInstallationPublicationFiles.class));
    }
    @Test void suppliedOwningFileFenceAndPublisherArePreserved() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPublicationFilesAutoConfiguration.class,
                ContractInstallationPublicationAutoConfiguration.class))
                .withBean(ContractInstallationPublicationFiles.class, () -> mock(ContractInstallationPublicationFiles.class))
                .withBean(ContractInstallationPublicationService.class, () -> mock(ContractInstallationPublicationService.class))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPublicationService.class)
                        .hasSingleBean(ContractInstallationPublicationFiles.class));
    }
}
