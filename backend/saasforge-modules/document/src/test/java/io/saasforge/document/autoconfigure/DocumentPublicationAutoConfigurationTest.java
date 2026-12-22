package io.saasforge.document.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentTemplatePublicationService;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.document.port.DocumentTemplatePublicationFinalizer;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.AuthorizationPort;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DocumentPublicationAutoConfigurationTest {
    @Test void registersPublicationReaderAndManagementWithRuntimeRenderers() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DocumentContentAutoConfiguration.class, DocumentRuntimeAutoConfiguration.class, DocumentRenderingAutoConfiguration.class, DocumentPublicationAutoConfiguration.class))
                .withBean(DocumentTemplateRepository.class, () -> mock(DocumentTemplateRepository.class))
                .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
                .withBean(DocumentTemplateRevisionRepository.class, () -> mock(DocumentTemplateRevisionRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(AuthorizationPort.class, () -> mock(AuthorizationPort.class))
                .withBean(AppContextResolver.class, () -> id -> new AppContext(id, "app", "App", 0L))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(Clock.class, Clock::systemUTC)
                .run(context -> assertThat(context).hasNotFailed()
                        .hasSingleBean(DocumentPublishedContentReader.class)
                        .hasSingleBean(DocumentTemplatePublicationService.class)
                        .hasSingleBean(DocumentTemplatePublicationFinalizer.class)
                        .hasSingleBean(DocumentTemplateManagementApplicationService.class)
                        .hasSingleBean(DocumentTemplateMappingResolver.class));
    }

    @Test void publicationPermissionConditionIsEvaluatedAfterIamAuthorizationRegistration() {
        assertThat(DocumentPublicationAutoConfiguration.class.getAnnotation(AutoConfiguration.class).afterName())
                .contains("io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration");
    }
}
