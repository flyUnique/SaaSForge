package io.saasforge.app.notification.file;

import io.saasforge.file.autoconfigure.FileRuntimeAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationPersistenceAutoConfiguration;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = NotificationPersistenceAutoConfiguration.class, before = FileRuntimeAutoConfiguration.class)
@ConditionalOnBean(NotificationRepository.class)
public class MessageTemplateFileMutationConfiguration {
    @Bean
    @ConditionalOnMissingBean
    MessageTemplateFileMutationGuard messageTemplateFileMutationGuard(NotificationRepository repository) {
        return new MessageTemplateFileMutationGuard(repository);
    }
}
