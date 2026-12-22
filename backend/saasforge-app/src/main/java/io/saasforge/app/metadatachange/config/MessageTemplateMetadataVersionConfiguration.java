package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.notification.MessageTemplateMetadataVersionProvider;
import io.saasforge.notification.autoconfigure.NotificationPersistenceAutoConfiguration;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({NotificationRepository.class, MetadataRevisionRepository.class})
public class MessageTemplateMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(MessageTemplateMetadataVersionProvider.class)
    MessageTemplateMetadataVersionProvider messageTemplateMetadataVersionProvider(NotificationRepository p0, MetadataSnapshotCodec codec) {
        return new MessageTemplateMetadataVersionProvider(p0, codec);
    }
}
