package io.saasforge.app.notification.messaging;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.messaging.asynctask.port.ConfiguredAsyncJobTargetProvider;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.port.config.MessagingBindingReferenceContributor;
import io.saasforge.messaging.port.config.MessagingBindingUseCatalog;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.NotificationConfiguredRouteQuery;
import io.saasforge.notification.port.NotificationDeliveryTargetCatalog;
import io.saasforge.notification.port.NotificationMqRuleReferences;
import io.saasforge.notification.port.NotificationRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class NotificationMqRoutingConfiguration {
    @Bean
    public NotificationDeliveryTargetCatalog notificationDeliveryTargetCatalog(MessagingBindingUseCatalog catalog, MessagingTargetResolver targets) {
        return new MessagingNotificationDeliveryTargetCatalog(catalog, targets);
    }
    @Bean
    public io.saasforge.notification.port.NotificationDeliveryRouting notificationDeliveryRouting(MessagingBindingUseCatalog catalog) {
        return new MessagingNotificationDeliveryRouting(catalog);
    }
    @Bean
    public NotificationConfiguredRouteQuery notificationConfiguredRouteQuery(NotificationRepository notifications, AsyncJobRepository jobs,
            MetadataRevisionRepository history, MetadataPublicationHeadRepository heads, MessageEventRuleMetadataSchema schema,
            io.saasforge.notification.port.NotificationHttpRepository httpDeliveries) {
        return new NotificationConfiguredRouteQuery(notifications,jobs,history,heads,schema,httpDeliveries);
    }
    @Bean
    public ConfiguredAsyncJobTargetProvider notificationConfiguredAsyncJobTargetProvider(NotificationConfiguredRouteQuery routes) {
        return new NotificationConfiguredAsyncJobTargetProvider(routes);
    }
    @Bean
    public MessagingBindingReferenceContributor notificationMqBindingReferences(NotificationMqRuleReferences references) {
        return (owner, code) -> owner.scope()==MetadataScope.APP && references.hasPublishedReference(owner.appId(),code);
    }
    @Bean
    public io.saasforge.app.metadatarelease.adapter.binding.MqRuleReferenceBindingProvider messageRuleMqTargetBinding(
            MessagingBindingUseCatalog catalog, MessagingTargetResolver targets,
            io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort owners,
            io.saasforge.metadatarelease.core.json.PortableArtifactJson json) {
        return new io.saasforge.app.metadatarelease.adapter.binding.MqRuleReferenceBindingProvider(catalog,targets,owners,json);
    }

}
