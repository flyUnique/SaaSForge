package io.saasforge.app.metadatarelease.config;

import io.saasforge.app.metadatarelease.adapter.binding.MessageTemplateReferenceBindingProvider;
import io.saasforge.notification.application.release.MessageTemplatePortableContent.ReferenceType;
import io.saasforge.notification.autoconfigure.NotificationTemplateReferenceAutoConfiguration;
import io.saasforge.notification.port.NotificationTemplateReferenceCatalog;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = NotificationTemplateReferenceAutoConfiguration.class, before = MetadataReleaseBindingConfiguration.class)
@ConditionalOnBean(NotificationTemplateReferenceCatalog.class)
public class MessageTemplateReferenceBindingConfiguration {
    @Bean @ConditionalOnMissingBean(name = "notificationNavigationTargetBinding")
    MessageTemplateReferenceBindingProvider notificationNavigationTargetBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.NAVIGATION_TARGET, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationNavigationPathBinding")
    MessageTemplateReferenceBindingProvider notificationNavigationPathBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.NAVIGATION_PATH, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationProviderTemplateBinding")
    MessageTemplateReferenceBindingProvider notificationProviderTemplateBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.PROVIDER_TEMPLATE, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationSignNameBinding")
    MessageTemplateReferenceBindingProvider notificationSignNameBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.SIGN_NAME, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationGlobalFromBinding")
    MessageTemplateReferenceBindingProvider notificationGlobalFromBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.GLOBAL_FROM, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationGlobalRegionBinding")
    MessageTemplateReferenceBindingProvider notificationGlobalRegionBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.GLOBAL_REGION, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationGlobalEndpointBinding")
    MessageTemplateReferenceBindingProvider notificationGlobalEndpointBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.GLOBAL_ENDPOINT, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationGlobalChannelBinding")
    MessageTemplateReferenceBindingProvider notificationGlobalChannelBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.GLOBAL_CHANNEL, catalog); }
    @Bean @ConditionalOnMissingBean(name = "notificationGlobalTaskBinding")
    MessageTemplateReferenceBindingProvider notificationGlobalTaskBinding(NotificationTemplateReferenceCatalog catalog) { return new MessageTemplateReferenceBindingProvider(ReferenceType.GLOBAL_TASK, catalog); }
}
