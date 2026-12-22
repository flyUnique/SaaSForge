package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.metadatarelease.adapter.MessageRuleMetadataContributor;
import io.saasforge.app.metadatarelease.adapter.MessageRulePortableArtifactExporter;
import io.saasforge.app.metadatarelease.adapter.MessageTemplateMetadataContributor;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.InstallationMaterialRepository;
import io.saasforge.metadatarelease.port.NativeBusinessReferenceBindingProvider;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.release.MessageRulePortableContent;
import io.saasforge.notification.application.release.MessageRuleCapabilityCatalog;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {MessageRuleSourceConfiguration.class, MessageTemplateContributorConfiguration.class, MessageRuleReferenceBindingConfiguration.class})
@ConditionalOnBean({MessageEventRuleInstallationService.class, MessageEventRuleMetadataSchema.class, MessageTemplateMetadataContributor.class,
        MessageRulePortableArtifactExporter.class, InstallationMaterialRepository.class, MetadataOwnerAuthorizationPort.class, PortableArtifactJson.class,
        ObjectMapper.class, Clock.class})
public class MessageRuleContributorConfiguration {
    @Bean @ConditionalOnMissingBean
    MessageRuleMetadataContributor messageRuleMetadataContributor(MessageEventRuleInstallationService service, MessageEventRuleMetadataSchema schema,
            MessageTemplateMetadataContributor templates, MessageRulePortableArtifactExporter exporter, InstallationMaterialRepository materials,
            MessageRulePortableContent content, MessageRuleCapabilityCatalog capabilities, ObjectProvider<NativeBusinessReferenceBindingProvider> references,
            MetadataOwnerAuthorizationPort owners, PortableArtifactJson json, ObjectMapper mapper, Clock clock) {
        return new MessageRuleMetadataContributor(service, schema, templates, exporter, materials, content, capabilities,
                references.orderedStream().toList(), owners, json, mapper, clock);
    }
}
