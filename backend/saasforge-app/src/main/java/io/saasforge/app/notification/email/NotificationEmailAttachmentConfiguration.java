package io.saasforge.app.notification.email;

import io.saasforge.file.application.FileApplicationService;
import io.saasforge.notification.port.EmailAttachmentFilePort;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.notification.application.email.EmailTemplateConfigurationParser;
import io.saasforge.notification.autoconfigure.NotificationPersistenceAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationEmailAutoConfiguration;
import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationPersistenceAutoConfiguration.class, NotificationEmailAutoConfiguration.class,
        FileRuntimeAutoConfiguration.class, AppContextResolverConfiguration.class})
@ConditionalOnBean({NotificationRepository.class, EmailTemplateConfigurationParser.class,
        FileApplicationService.class, AppContextResolver.class})
public class NotificationEmailAttachmentConfiguration {

    @Bean
    @ConditionalOnMissingBean(EmailAttachmentFilePort.class)
    public EmailAttachmentFilePort emailAttachmentFilePort(
            FileApplicationService fileApplicationService,
            AppContextResolver appContextResolver,
            NotificationRepository notificationRepository,
            EmailTemplateConfigurationParser emailTemplateConfigurationParser
    ) {
        return new FileModuleEmailAttachmentAdapter(fileApplicationService, appContextResolver,
                notificationRepository, emailTemplateConfigurationParser);
    }
}
