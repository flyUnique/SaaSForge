package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.document.file.DocumentInstallationFileAdapter;
import io.saasforge.app.document.file.DocumentInstallationFileAutoConfiguration;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.autoconfigure.DocumentInstallationServicesAutoConfiguration;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.ReleaseAttachmentRepository;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DocumentInstallationFileConfigurationTest {
    @Test void registersOneAdapterForTargetValidationPublicationFencesAndNativeBindingAuthority() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentInstallationFileAutoConfiguration.class,DocumentInstallationServicesAutoConfiguration.class))
                .withBean(DocumentTemplateInstallationRepository.class,()->mock(DocumentTemplateInstallationRepository.class))
                .withBean(DocumentTemplateRevisionRepository.class,()->mock(DocumentTemplateRevisionRepository.class))
                .withBean(InstallationMaterialRepository.class,()->mock(InstallationMaterialRepository.class))
                .withBean(ReleaseAttachmentRepository.class,()->mock(ReleaseAttachmentRepository.class))
                .withBean(FileApplicationService.class,()->mock(FileApplicationService.class))
                .withBean(MetadataOwnerAuthorizationPort.class,()->mock(MetadataOwnerAuthorizationPort.class))
                .withBean(NativeInstallationJournal.class,()->mock(NativeInstallationJournal.class))
                .withBean(DocumentTemplateContentCodec.class,()->new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()))
                .withBean(PlatformTransactionManager.class,()->mock(PlatformTransactionManager.class)).withBean(Clock.class,Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(DocumentInstallationFileAdapter.class).hasSingleBean(DocumentInstallationValidator.class)
                            .hasSingleBean(DocumentInstallationPublicationFiles.class).hasSingleBean(DocumentTemplateInstallationService.class);
                    assertThat(context.getBean(DocumentInstallationValidator.class)).isSameAs(context.getBean(DocumentInstallationPublicationFiles.class));
                });
    }
    @Test void missingActualFileServiceDoesNotProduceAReadyTargetAdapter() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentInstallationFileAutoConfiguration.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DocumentInstallationFileAdapter.class));
    }
}
