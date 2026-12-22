package io.saasforge.document.autoconfigure;

import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationSourcePort;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class DocumentInstallationRenderingAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DocumentInstallationRenderingAutoConfiguration.class))
            .withBean(DocumentTemplateInstallationService.class, () -> mock(DocumentTemplateInstallationService.class))
            .withBean(DocumentTemplateInstallationRepository.class, () -> mock(DocumentTemplateInstallationRepository.class))
            .withBean(DocumentRenderApplicationService.class, () -> mock(DocumentRenderApplicationService.class));
    @Test void qualifiedSourcePortIsMandatoryAndNoOrdinarySourceFallbackIsRegistered() {
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(DocumentInstallationRenderApplicationService.class));
        runner.withBean(DocumentInstallationSourcePort.class, () -> mock(DocumentInstallationSourcePort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(DocumentInstallationRenderApplicationService.class));
    }
}
