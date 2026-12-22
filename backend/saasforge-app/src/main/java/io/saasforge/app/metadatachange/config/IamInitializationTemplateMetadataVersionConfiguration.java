package io.saasforge.app.metadatachange.config;

import io.saasforge.app.metadatachange.adapter.iam.IamInitializationTemplateMetadataVersionProvider;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, MetadataChangePersistenceAutoConfiguration.class},
        before = MetadataChangeRuntimeAutoConfiguration.class)
@ConditionalOnBean({IamTenantAppInitializationRepository.class, MetadataRevisionRepository.class})
public class IamInitializationTemplateMetadataVersionConfiguration {
    @Bean
    @ConditionalOnMissingBean(IamInitializationTemplateMetadataVersionProvider.class)
    IamInitializationTemplateMetadataVersionProvider iamInitializationTemplateMetadataVersionProvider(IamTenantAppInitializationRepository p0, MetadataSnapshotCodec codec) {
        return new IamInitializationTemplateMetadataVersionProvider(p0, codec);
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.app.iam.application.IamInitializationHistoryService.class)
    io.saasforge.app.iam.application.IamInitializationHistoryService iamInitializationHistoryService(
            IamTenantAppInitializationRepository repository, IamInitializationTemplateMetadataVersionProvider provider,
            MetadataSnapshotCodec codec) {
        return new io.saasforge.app.iam.application.IamInitializationHistoryService(repository, provider, codec);
    }
}
