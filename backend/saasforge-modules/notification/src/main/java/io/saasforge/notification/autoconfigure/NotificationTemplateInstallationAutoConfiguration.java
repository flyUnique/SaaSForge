package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.notification.application.MessageTemplateDefinitionValidator;
import io.saasforge.notification.application.MessageTemplateInstallationService;
import io.saasforge.notification.port.MessageInstallationRepository;
import io.saasforge.notification.port.NotificationRepository;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationInstallationPersistenceAutoConfiguration.class, NotificationRuntimeAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration", "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({NotificationRepository.class, MessageInstallationRepository.class, MetadataOwnerAuthorizationPort.class,
        MessageTemplateDefinitionValidator.class, io.saasforge.notification.port.MessageTemplateInstallationFilePort.class, Clock.class})
public class NotificationTemplateInstallationAutoConfiguration {
    @Bean @ConditionalOnMissingBean
    MessageTemplateInstallationService messageTemplateInstallationService(io.saasforge.metadata.installation.NativeInstallationJournal journal, NotificationRepository runtime, MessageInstallationRepository installations,
            MetadataOwnerAuthorizationPort authority, MessageTemplateDefinitionValidator validator, io.saasforge.notification.port.MessageTemplateInstallationFilePort files, Clock clock) {
        return new MessageTemplateInstallationService(journal, runtime, installations, authority, validator, files, clock);
    }
}
