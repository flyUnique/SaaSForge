package io.saasforge.document.autoconfigure;

import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.document.port.DocumentInstallationSourcePort;
import io.saasforge.document.port.DocumentTemplateInstallationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {DocumentInstallationServicesAutoConfiguration.class, DocumentRenderingAutoConfiguration.class})
@ConditionalOnBean({DocumentTemplateInstallationService.class, DocumentTemplateInstallationRepository.class, DocumentInstallationSourcePort.class, DocumentRenderApplicationService.class})
public class DocumentInstallationRenderingAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    DocumentInstallationRenderApplicationService documentInstallationRenderApplicationService(DocumentTemplateInstallationService installations,
            DocumentTemplateInstallationRepository revisions, DocumentInstallationSourcePort sources, DocumentRenderApplicationService renderer) {
        return new DocumentInstallationRenderApplicationService(installations, revisions, sources, renderer);
    }
}
