package io.saasforge.notification.autoconfigure;

import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.notification.adapter.persistence.mybatis.MessageTemplateEntity;
import io.saasforge.notification.adapter.persistence.mybatis.MessageEventRuleEntity;
import io.saasforge.notification.adapter.persistence.mybatis.NotificationRuntimeContents;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = NotificationPersistenceAutoConfiguration.class)
public class NotificationCacheAutoConfiguration {
    @Bean
    NativeMetadataContentDefinition<MessageTemplateEntity> notificationTemplateContent() {
        return NotificationRuntimeContents.TEMPLATE;
    }

    @Bean
    NativeMetadataContentDefinition<MessageEventRuleEntity> notificationRuleContent() {
        return NotificationRuntimeContents.RULE;
    }
}
