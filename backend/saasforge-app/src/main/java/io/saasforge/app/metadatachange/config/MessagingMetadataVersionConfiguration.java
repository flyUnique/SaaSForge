package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.messaging.MessagingMetadataProjectionCache;
import io.saasforge.app.metadatachange.adapter.messaging.MessagingMetadataVersionProvider;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.messaging.autoconfigure.MessagingConfigurationPersistenceAutoConfiguration;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after={MessagingConfigurationPersistenceAutoConfiguration.class,MetadataChangePersistenceAutoConfiguration.class},before=MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({MessagingConnectionRepository.class,MessagingBindingRepository.class,MessagingSubscriptionRepository.class,MetadataRevisionRepository.class})
public class MessagingMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(MessagingMetadataProjectionCache.class)
    MessagingMetadataProjectionCache messagingMetadataProjectionCache(ObjectProvider<NativeMetadataContentCache> cache) {
        return new MessagingMetadataProjectionCache(cache.getIfAvailable());
    }
    @Bean
    @ConditionalOnMissingBean(name="messagingConnectionContentDefinition")
    NativeMetadataContentDefinition<MessagingMetadataProjectionCache.Row> messagingConnectionContentDefinition() { return MessagingMetadataProjectionCache.CONNECTION; }
    @Bean
    @ConditionalOnMissingBean(name="messagingBindingContentDefinition")
    NativeMetadataContentDefinition<MessagingMetadataProjectionCache.Row> messagingBindingContentDefinition() { return MessagingMetadataProjectionCache.BINDING; }
    @Bean
    @ConditionalOnMissingBean(name="messagingSubscriptionContentDefinition")
    NativeMetadataContentDefinition<MessagingMetadataProjectionCache.Row> messagingSubscriptionContentDefinition() { return MessagingMetadataProjectionCache.SUBSCRIPTION; }
    @Bean
    @ConditionalOnMissingBean(name="messagingConnectionMetadataVersionProvider")
    MessagingMetadataVersionProvider messagingConnectionMetadataVersionProvider(MessagingConnectionRepository connections,MessagingBindingRepository bindings,
            MessagingSubscriptionRepository subscriptions,MetadataSnapshotCodec codec,MessagingMetadataProjectionCache cache) {
        return new MessagingMetadataVersionProvider(MessagingResourceKind.CONNECTION,connections,bindings,subscriptions,codec,cache);
    }
    @Bean
    @ConditionalOnMissingBean(name="messagingBindingMetadataVersionProvider")
    MessagingMetadataVersionProvider messagingBindingMetadataVersionProvider(MessagingConnectionRepository connections,MessagingBindingRepository bindings,
            MessagingSubscriptionRepository subscriptions,MetadataSnapshotCodec codec,MessagingMetadataProjectionCache cache) {
        return new MessagingMetadataVersionProvider(MessagingResourceKind.BINDING,connections,bindings,subscriptions,codec,cache);
    }
    @Bean
    @ConditionalOnMissingBean(name="messagingSubscriptionMetadataVersionProvider")
    MessagingMetadataVersionProvider messagingSubscriptionMetadataVersionProvider(MessagingConnectionRepository connections,MessagingBindingRepository bindings,
            MessagingSubscriptionRepository subscriptions,MetadataSnapshotCodec codec,MessagingMetadataProjectionCache cache) {
        return new MessagingMetadataVersionProvider(MessagingResourceKind.SUBSCRIPTION,connections,bindings,subscriptions,codec,cache);
    }
}
