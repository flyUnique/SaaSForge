package io.saasforge.notification.autoconfigure;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.notification.adapter.binding.ConfiguredNotificationTemplateReferenceCatalog;
import io.saasforge.notification.adapter.binding.NotificationTemplateReferenceProperties;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = NotificationProviderBindingAutoConfiguration.class)
@ConditionalOnBean({NotificationProviderBindingCatalog.class, MetadataOwnerAuthorizationPort.class})
@EnableConfigurationProperties(NotificationTemplateReferenceProperties.class)
public class NotificationTemplateReferenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(NotificationTemplateReferenceCatalog.class)
    NotificationTemplateReferenceCatalog notificationTemplateReferenceCatalog(NotificationProviderBindingCatalog providers,
            NotificationTemplateReferenceProperties properties, MetadataOwnerAuthorizationPort owners) {
        return new ConfiguredNotificationTemplateReferenceCatalog(providers, properties, owners);
    }
}
