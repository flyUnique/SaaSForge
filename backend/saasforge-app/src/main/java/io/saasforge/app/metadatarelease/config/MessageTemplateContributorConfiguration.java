package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageTemplatePortableArtifactExporter;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.autoconfigure.NotificationTemplateReferenceAutoConfiguration;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {MessageTemplateSourceConfiguration.class, NotificationTemplateReferenceAutoConfiguration.class, MetadataReleaseJsonConfiguration.class})
@ConditionalOnBean({MessageTemplateInstallationService.class, MessageTemplatePortableArtifactExporter.class, InstallationMaterialRepository.class,
        NotificationProviderBindingCatalog.class, NotificationTemplateReferenceCatalog.class, MetadataOwnerAuthorizationPort.class,
        PortableArtifactJson.class, ObjectMapper.class, Clock.class})
public class MessageTemplateContributorConfiguration {
    @Bean
    @ConditionalOnMissingBean
    MessageTemplateMetadataContributor messageTemplateMetadataContributor(MessageTemplateInstallationService service,
            MessageTemplatePortableArtifactExporter exporter, InstallationMaterialRepository materials, NotificationProviderBindingCatalog providers,
            NotificationTemplateReferenceCatalog references, MetadataOwnerAuthorizationPort owners, PortableArtifactJson json,
            ObjectMapper mapper, Clock clock) {
        return new MessageTemplateMetadataContributor(service, exporter, materials, providers, references, owners, json, mapper, clock);
    }
}
