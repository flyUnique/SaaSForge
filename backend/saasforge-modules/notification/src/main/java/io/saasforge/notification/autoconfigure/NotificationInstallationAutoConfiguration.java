package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadatachange.application.OwnedMetadataChangeService;
import io.saasforge.metadatachange.autoconfigure.OwnedMetadataChangeAutoConfiguration;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.MessageEventRuleInstallationService;
import io.saasforge.notification.application.MessageRuleValidator;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationInstallationPersistenceAutoConfiguration.class, NotificationRuntimeAutoConfiguration.class,
        NotificationMetadataAutoConfiguration.class, OwnedMetadataChangeAutoConfiguration.class})
@ConditionalOnBean({NotificationRepository.class, MessageInstallationRepository.class, MetadataPublicationHeadRepository.class,
        OwnedMetadataChangeService.class, MessageEventRuleMetadataSchema.class, MetadataOwnerAuthorizationPort.class, MessageRuleValidator.class, Clock.class})
public class NotificationInstallationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    MessageEventRuleInstallationService messageEventRuleInstallationService(NotificationRepository runtime, MessageInstallationRepository installations,
            MetadataPublicationHeadRepository heads, OwnedMetadataChangeService history, MessageEventRuleMetadataSchema schema,
            MetadataOwnerAuthorizationPort authority, MessageRuleValidator validator, Clock clock) {
        return new MessageEventRuleInstallationService(runtime, installations, heads, history, schema, authority, validator, clock);
    }
}
