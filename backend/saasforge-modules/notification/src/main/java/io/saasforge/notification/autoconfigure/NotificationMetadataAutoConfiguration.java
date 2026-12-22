package io.saasforge.notification.autoconfigure;

import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataChangeRecorder;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.metadatarelease.autoconfigure.MetadataPublicationPersistenceAutoConfiguration;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import io.saasforge.notification.adapter.metadata.MessageEventRuleLifecycleProvider;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataAccessPolicy;
import io.saasforge.notification.adapter.metadata.MessageEventRuleMetadataSchema;
import io.saasforge.notification.application.MessageEventRulePublicationCoordinator;
import io.saasforge.notification.port.NotificationRepository;
import io.saasforge.security.AuthorizationPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {NotificationPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class,
        MetadataPublicationPersistenceAutoConfiguration.class}, before = NotificationRuntimeAutoConfiguration.class)
@ConditionalOnBean({NotificationRepository.class, MetadataRevisionRepository.class, MetadataPublicationHeadRepository.class})
public class NotificationMetadataAutoConfiguration {
    @Bean @ConditionalOnMissingBean MessageEventRuleMetadataSchema messageEventRuleMetadataSchema(MetadataSnapshotCodec codec) { return new MessageEventRuleMetadataSchema(codec); }
    @Bean @ConditionalOnMissingBean MessageEventRuleMetadataAccessPolicy messageEventRuleMetadataAccessPolicy(AuthorizationPort authorization) { return new MessageEventRuleMetadataAccessPolicy(authorization); }
    @Bean @ConditionalOnMissingBean MessageEventRuleLifecycleProvider messageEventRuleLifecycleProvider(MetadataPublicationHeadRepository heads, NotificationRepository runtime, MessageEventRuleMetadataAccessPolicy access) {
        return new MessageEventRuleLifecycleProvider(heads, runtime, access);
    }
    @Bean @ConditionalOnMissingBean MessageEventRulePublicationCoordinator messageEventRulePublicationCoordinator(NotificationRepository runtime, MetadataPublicationHeadRepository heads,
            MetadataRevisionRepository history, MetadataChangeRecorder recorder, MessageEventRuleMetadataSchema schema, MessageEventRuleMetadataAccessPolicy access, Clock clock) {
        return new MessageEventRulePublicationCoordinator(runtime, heads, history, recorder, schema, access, clock);
    }
}
