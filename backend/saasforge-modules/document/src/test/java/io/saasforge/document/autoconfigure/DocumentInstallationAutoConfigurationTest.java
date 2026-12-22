package io.saasforge.document.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.application.DocumentTemplateContentCodec;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationPublicationFiles;
import io.saasforge.document.port.DocumentInstallationValidator;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DocumentInstallationAutoConfigurationTest {
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(DocumentInstallationPersistenceAutoConfiguration.class, DocumentInstallationServicesAutoConfiguration.class))
                .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
                .withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(DocumentTemplateContentCodec.class, () -> new DocumentTemplateContentCodec(new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build()))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class)).withBean(Clock.class, Clock::systemUTC);
    }
    @Test void assemblesNativePersistenceAndServiceAfterActualTargetFilePorts() {
        runner().withBean(DocumentInstallationValidator.class, () -> mock(DocumentInstallationValidator.class))
                .withBean(DocumentInstallationPublicationFiles.class, () -> mock(DocumentInstallationPublicationFiles.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(DocumentTemplateInstallationRepository.class).hasSingleBean(DocumentTemplateInstallationService.class));
    }
    @Test void unavailableTargetValidatorCannotProduceAnInstallationService() {
        runner().run(context -> assertThat(context).hasNotFailed().hasSingleBean(DocumentTemplateInstallationRepository.class).doesNotHaveBean(DocumentTemplateInstallationService.class));
    }
}
